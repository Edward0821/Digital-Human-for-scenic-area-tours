# ============================================================
# ES 全量同步一键脚本（答辩演示 / 部署收尾用）
# 场景：mysql 插入/修改景点后，ES 索引需手动全量同步
#       （容器 mysql 未开 binlog，增量降级为手动全量——部署口径）
# 用法：右键 → 使用 PowerShell 运行；或 .\sync-search.ps1
# 前置：栈已启动（start-all.sh 跑完），admin 账号可登录
# ============================================================
$ErrorActionPreference = "Stop"
$Base = "http://localhost/api/v1"

# ① 取图形验证码 → 从 Redis 侧拿不到，改为调用验证码接口后直接读 Redis 容器
function Invoke-AdminSync {
    $cap = Invoke-RestMethod -Uri "$Base/auth/captcha" -Method Get
    $cid = $cap.data.captchaId

    # 验证码文本存在 Redis（scenic:captcha:<id>），经 docker exec 读取——演示机无需装 redis-cli
    $code = (docker exec scenic-redis redis-cli GET "scenic:captcha:$cid") -as [string]
    $code = $code.Trim()

    $login = Invoke-RestMethod -Uri "$Base/auth/login" -Method Post `
        -ContentType "application/json; charset=utf-8" `
        -Body (@{
            loginType  = "password"
            username   = "admin"
            password   = "Admin#123456"
            captchaId  = $cid
            captchaCode = $code
        } | ConvertTo-Json -Compress)

    $token = $login.data.tokenValue
    Write-Host "[1/2] 管理员登录成功（token=$($token.Substring(0,8))...）" -ForegroundColor Green

    # ② 触发全量同步
    $sync = Invoke-RestMethod -Uri "$Base/admin/search/sync" -Method Post `
        -Headers @{ Authorization = "Bearer $token" }
    if ($sync.code -eq 0) {
        Write-Host "[2/2] ES 全量同步完成：共 $($sync.data.synced) 条景点已入索引" -ForegroundColor Green
        Write-Host "      现在去前端搜索新插入的景点即可命中。" -ForegroundColor Cyan
    } else {
        Write-Host "同步失败：$($sync.message)" -ForegroundColor Red
        exit 1
    }
}

try {
    Invoke-AdminSync
} catch {
    Write-Host "执行失败：$($_.Exception.Message)" -ForegroundColor Red
    Write-Host "请确认：① Docker Desktop 已启动 ② start-all.sh 已跑完 ③ 栈健康（浏览器能打开首页）" -ForegroundColor Yellow
    exit 1
}
