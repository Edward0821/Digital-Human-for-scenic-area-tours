# ============================================================
# 交付包一键启动——PowerShell 版（部署实测 12-21 补：纯净 Windows 环境无 Git Bash）
# 与 start-all.sh 完全等价：load 镜像 → .env 检查 → 四套 compose（kafka→主栈→search→flink）
#   → 提交 Flink 画像作业 → 建埋点 topic → 健康检查汇总
# 用法（任选其一）：
#   右键 start-all.ps1 → "使用 PowerShell 运行"
#   或：cd deploy/delivery; powershell -ExecutionPolicy Bypass -File start-all.ps1
# 前置：目标机装好 Docker Desktop 且已启动；images/ 有自建镜像 tar
#       （或目标机可访问 DaoCloud 源拉取第三方——见 images-manifest.txt）
# 注：PowerShell 无 MSYS 路径改写问题，容器内路径直接写 /opt/... 即可
# ============================================================
$ErrorActionPreference = "Stop"

$ScriptDir = Split-Path -Parent $MyInvocation.MyCommand.Path
$DeployDir = Split-Path -Parent $ScriptDir
$ImageDir  = Join-Path $ScriptDir "images"

function Step($msg) { Write-Host ""; Write-Host "========== [$msg] ==========" }

# wait_for <描述> <重试次数> <scriptblock：返回 $true 即通过>
function Wait-For([string]$desc, [int]$tries, [scriptblock]$check) {
    # 探活命令的 stderr（如 mysqladmin 的 world-writable 告警）在 PS5.1 + EAP=Stop 下
    # 会被当终止错误——探活期间降级为 Continue，循环外恢复
    $prevEap = $ErrorActionPreference
    $ErrorActionPreference = "Continue"
    try {
        for ($i = 1; $i -le $tries; $i++) {
            if (& $check) { Write-Host "[OK] $desc"; return $true }
            Write-Host "  ...等待 $desc（$i/$tries）"; Start-Sleep -Seconds 5
        }
        Write-Host "[FAIL] $desc 超时——按 README 常见坑排查"; return $false
    } finally {
        $ErrorActionPreference = $prevEap
    }
}

# ============ 1/7 加载交付镜像 ============
Step "1/7 加载交付镜像"
$tars = Get-ChildItem -Path $ImageDir -Filter *.tar.gz -ErrorAction SilentlyContinue
if ($tars) {
    foreach ($f in $tars) {
        Write-Host "[load] $($f.Name)"
        docker load -i $f.FullName | Out-Null
        if ($LASTEXITCODE -ne 0) { throw "docker load 失败：$($f.Name)" }
    }
} else {
    Write-Host "[跳过] images/ 无 tar 包——假设目标机可拉取（按 images-manifest.txt 核对 docker images）"
}

# ============ 2/7 环境文件 .env ============
Step "2/7 环境文件 .env"
$envFile = Join-Path $DeployDir ".env"
if (-not (Test-Path $envFile)) {
    Copy-Item (Join-Path $DeployDir ".env.example") $envFile
    Write-Host "[动作] 已生成 deploy/.env（含默认密码，正式环境请修改 MYSQL_ROOT_PASSWORD / MYSQL_APP_PASSWORD）"
} else {
    Write-Host "[OK] deploy/.env 已存在"
}
$rootPassword = (Get-Content $envFile | Where-Object { $_ -match "^MYSQL_ROOT_PASSWORD=" } |
    Select-Object -First 1) -replace "^MYSQL_ROOT_PASSWORD=", ""

# ============ 3/7 Kafka ============
Step "3/7 Kafka（埋点/问答消息队列，KRaft 单机）"
docker compose -f (Join-Path $DeployDir "docker-compose.kafka.yml") up -d
$ok = Wait-For "Kafka broker 可用" 60 {   # KRaft 冷启动+旧卷恢复实测可超 3 分钟，窗口 5 分钟
    docker exec scenic-kafka /opt/kafka/bin/kafka-broker-api-versions.sh --bootstrap-server localhost:9092 2>$null
    return ($LASTEXITCODE -eq 0)
}
if (-not $ok) { throw "Kafka 启动超时" }

# ============ 4/7 主部署栈 ============
Step "4/7 主部署栈（scenic-mysql + scenic-redis + backend×2 + web）"
docker compose -f (Join-Path $DeployDir "docker-compose.yml") up -d
$ok = Wait-For "MySQL 健康（初始化脚本自动执行 mysql/init/*.sql）" 60 {
    docker exec scenic-mysql mysqladmin ping -h 127.0.0.1 -uroot -p"$rootPassword" --silent 2>$null
    return ($LASTEXITCODE -eq 0)
}
if (-not $ok) { throw "MySQL 启动超时" }
$ok = Wait-For "Redis 可用" 12 {
    docker exec scenic-redis redis-cli ping 2>$null
    return ($LASTEXITCODE -eq 0)
}
if (-not $ok) { throw "Redis 启动超时" }

# ============ 5/7 ES + Kibana ============
Step "5/7 Elasticsearch + Kibana（全文搜索）"
docker compose -f (Join-Path $DeployDir "docker-compose.search.yml") up -d
$ok = Wait-For "ES 集群 green/yellow" 30 {
    try {
        $h = (curl.exe -s http://localhost:9200/_cluster/health | ConvertFrom-Json).status
        return ($h -eq "green" -or $h -eq "yellow")
    } catch { return $false }
}
if (-not $ok) { throw "ES 启动超时" }

# ============ 6/7 Flink 集群 + 画像作业 ============
Step "6/7 Flink 集群 + 画像作业"
docker compose -f (Join-Path $DeployDir "docker-compose.flink.yml") up -d
$ok = Wait-For "Flink JobManager Web UI" 24 {
    try { (curl.exe -s http://localhost:8081/overview) -ne $null } catch { return $false }
}
if (-not $ok) { throw "Flink JobManager 启动超时" }

# 埋点 topic（幂等创建）
docker exec scenic-kafka /opt/kafka/bin/kafka-topics.sh --bootstrap-server localhost:9092 `
    --create --if-not-exists --topic scenic-track --partitions 3 --replication-factor 1

# 提交画像作业（jar 由 compose 挂载在 /opt/job-jar；--redis-password "" 是踩坑清单 #3）
# PowerShell 5.1 会丢弃 "" 空字符串实参、整段含引号字符串经 docker exec 传递时
# 引号配对也会被打乱（PS 7.3 才修复）——因此提交命令放在 submit-job.sh 里，
# 经 docker cp + bash 执行，引号语义由容器内 bash 保证，PS 只传无引号参数
docker cp "$PSScriptRoot\submit-job.sh" scenic-flink-jobmanager:/opt/submit-job.sh
docker exec scenic-flink-jobmanager bash /opt/submit-job.sh
if ($LASTEXITCODE -ne 0) {
    Write-Host "[提醒] 作业可能已提交过（flink run -d 幂等报错可忽略），Web UI http://localhost:8081 核对"
}

# ============ 7/7 整体验证 ============
Step "7/7 整体验证"
Write-Host "-- 容器清单（期望 8 个 Up：kafka/mysql/redis/backend/backend2/web/es/kibana + flink×2）--"
docker ps --format "table {{.Names}}\t{{.Status}}"
Write-Host "-- 后端健康（经 Nginx 负载均衡，多刷几次看 X-Upstream-Addr 在两实例间轮换）--"
for ($i = 1; $i -le 4; $i++) {
    $code = curl.exe -s -o NUL -w "%{http_code}" http://localhost/api/v1/health
    Write-Host "health #$i -> HTTP $code"
}
$health = curl.exe -s http://localhost/api/v1/health
Write-Host ($health.Substring(0, [Math]::Min(200, $health.Length)))
Write-Host "-- ES 索引数据量 --"
$esCount = curl.exe -s http://localhost:9200/scenic_spot/_count
if ($esCount -notmatch '"value"' -or $esCount -match '"value":0') {
    Write-Host "   索引为空（首次部署正常现象），调用 sync-search.ps1 自动全量同步..."
    & (Join-Path $PSScriptRoot "sync-search.ps1")
} else {
    Write-Host "   $esCount"
}

Write-Host ""
Write-Host "========== 全部完成 =========="
Write-Host "浏览器打开 http://localhost/ （admin / Admin#123456 + 图形验证码）"
Write-Host "收尾三件事见 README：ES 全量同步 / 画像闭环验证 / 负载均衡演示"
