<script setup>
/**
 * 审计中心（第十二周任务 B1）——日志采集与显示的"显示"端，必须三页：
 * Tab1 系统日志：LOG-1，读 logback 落盘文件尾部（tail N 行），级别 + 关键字过滤
 *   ——这正是"审计你系统异常的窗口"（不落库，后端直接扫 logs/scenic.log）
 * Tab2 操作日志：LOG-2，sys_operation_log 分页，action 筛选（点赞收藏这类，AOP 自动记录）
 * Tab3 登录日志：LOG-3，sys_login_log 分页，成功/失败筛选（连续失败 = 爆破信号，失败也记）
 *
 * 仅 ADMIN 可用（路由守卫 requiresAdmin + 后端 @SaCheckPermission("log:audit") 双保险）。
 * LOG-2/3 后端是真分页（page/size → total/has_more/list），服务端分页翻页；
 * 与 /perm 的本地分页不同：审计数据持续增长，不能一次全量拉回。
 *
 * 第十三周任务 B2：两张日志表改用 Element Plus el-table，列加 sortable（点表头排序，
 * 老师点名功能），时间列默认倒序；分页统一 el-pagination（组件化标准 B3）。
 * 第十三周闭环：跨页排序已通——列改 sortable="custom"，@sort-change 把 prop+order
 * 传给后端（/admin/logs/* 新增 sortBy/order 白名单参数），排序在数据库层生效，
 * 翻页后顺序保持；本页不再做"当前页 10 条"的本地重排（会和后端排序打架）。
 */
import { onMounted, ref } from 'vue'
import { http } from '../api/http'

const tab = ref('system')
const msg = ref('')
const ok = ref(false)

function flash(text, success = true) {
  msg.value = text
  ok.value = success
  setTimeout(() => (msg.value = ''), 3000)
}

function fmtTime(t) {
  return t ? String(t).replace('T', ' ').slice(0, 19) : ''
}

/** el-table @sort-change 的 order → 后端 order 参数；取消排序=回到默认 createdAt 倒序 */
function toSortState({ prop, order }) {
  if (!order || !prop) return { sortBy: 'createdAt', order: 'desc' }
  return { sortBy: prop, order: order === 'ascending' ? 'asc' : 'desc' }
}

// ---- Tab1 系统日志 ----
const sysLines = ref([])
const sysLevel = ref('')
const sysKeyword = ref('')
const sysLoading = ref(false)
const sysFile = ref('')
const LEVELS = ['ERROR', 'WARN', 'INFO', 'DEBUG']

async function loadSystem() {
  sysLoading.value = true
  try {
    const { data: res } = await http.get('/admin/logs/system', {
      params: { lines: 200, level: sysLevel.value || undefined, keyword: sysKeyword.value || undefined },
    })
    sysFile.value = res.data?.file || ''
    sysLines.value = (res.data?.list || []).slice().reverse() // 后端倒序返回（最新在前），正着读更顺手
  } catch (e) {
    flash(e.response?.data?.message || e.message, false)
  } finally {
    sysLoading.value = false
  }
}

/** 按级别给日志行上色：ERROR 红 / WARN 黄，异常一眼可见 */
function levelClass(line) {
  const c = line.content
  if (c.includes('ERROR')) return 'lv-error'
  if (c.includes('WARN')) return 'lv-warn'
  return ''
}

// ---- 服务端分页通用（契约 1.4 出参：total + has_more + list） ----
function useServerPager(loader) {
  const page = ref(1)
  const size = ref(10)
  const total = ref(0)
  const hasMore = ref(false)
  const list = ref([])
  const loading = ref(false)

  async function go(p) {
    loading.value = true
    try {
      page.value = Math.max(1, p)
      await loader()
    } finally {
      loading.value = false
    }
  }
  function apply(resData) {
    total.value = resData?.total || 0
    hasMore.value = !!resData?.has_more
    list.value = resData?.list || []
  }
  return { page, size, total, hasMore, list, loading, go, apply }
}

// ---- Tab2 操作日志 ----
const opActions = ['qa:ask', 'file:upload', 'like', 'favorite', 'kb:update']
const opAction = ref('')
const opSort = ref({ sortBy: 'createdAt', order: 'desc' })
const opPager = useServerPager(loadOperations)

/** 表头点击 → 更新排序状态并回第一页（跨页排序：后端按白名单列 ORDER BY） */
function onOpSortChange(payload) {
  opSort.value = toSortState(payload)
  opPager.go(1)
}

async function loadOperations() {
  try {
    const { data: res } = await http.get('/admin/logs/operations', {
      params: {
        page: opPager.page.value,
        size: opPager.size.value,
        action: opAction.value || undefined,
        sortBy: opSort.value.sortBy,
        order: opSort.value.order,
      },
    })
    opPager.apply(res.data)
  } catch (e) {
    flash(e.response?.data?.message || e.message, false)
  }
}

// ---- Tab3 登录日志 ----
const loginSuccess = ref('') // '' = 全部；'true' 成功；'false' 失败（爆破审计）
const loginSort = ref({ sortBy: 'createdAt', order: 'desc' })
const loginPager = useServerPager(loadLogins)

function onLoginSortChange(payload) {
  loginSort.value = toSortState(payload)
  loginPager.go(1)
}

async function loadLogins() {
  try {
    const { data: res } = await http.get('/admin/logs/logins', {
      params: {
        page: loginPager.page.value,
        size: loginPager.size.value,
        // 契约 success 是布尔参数：'' 全部、'true'/'false' 传布尔
        success: loginSuccess.value === '' ? undefined : loginSuccess.value === 'true',
        sortBy: loginSort.value.sortBy,
        order: loginSort.value.order,
      },
    })
    loginPager.apply(res.data)
  } catch (e) {
    flash(e.response?.data?.message || e.message, false)
  }
}

function switchTab(t) {
  tab.value = t
  if (t === 'system') loadSystem()
  else if (t === 'operations') opPager.go(1)
  else if (t === 'logins') loginPager.go(1)
}

onMounted(loadSystem)
</script>

<template>
  <div class="audit-view">
    <h2>审计中心（系统日志 / 操作日志 / 登录日志）</h2>
    <p v-if="msg" :class="ok ? 'banner ok' : 'banner err'">{{ msg }}</p>

    <div class="tabs">
      <button :class="{ active: tab === 'system' }" @click="switchTab('system')">① 系统日志</button>
      <button :class="{ active: tab === 'operations' }" @click="switchTab('operations')">② 操作日志</button>
      <button :class="{ active: tab === 'logins' }" @click="switchTab('logins')">③ 登录日志</button>
    </div>

    <!-- ① 系统日志：tail + 级别/关键字过滤 -->
    <section v-if="tab === 'system'" class="card">
      <h3>系统日志（logback 落盘文件尾部——审计系统异常的窗口）</h3>
      <div class="form-row">
        <select v-model="sysLevel" @change="loadSystem">
          <option value="">全部级别</option>
          <option v-for="lv in LEVELS" :key="lv" :value="lv">{{ lv }}</option>
        </select>
        <input v-model="sysKeyword" placeholder="关键字搜索，如 Exception" @keyup.enter="loadSystem" />
        <button @click="loadSystem">{{ sysLoading ? '查询中…' : '查询' }}</button>
      </div>
      <p class="hint">来源文件：<code>{{ sysFile || 'logs/scenic.log' }}</code>（服务端 tail 最新 200 行）</p>
      <div class="log-box">
        <div v-for="l in sysLines" :key="l.line" :class="['log-line', levelClass(l)]">
          <span class="lineno">{{ l.line }}</span>
          <span>{{ l.content }}</span>
        </div>
        <p v-if="!sysLines.length && !sysLoading" class="hint empty">暂无匹配日志（换个关键字，或去触发一些操作再回来）</p>
      </div>
    </section>

    <!-- ② 操作日志：分页 + action 筛选 -->
    <section v-if="tab === 'operations'" class="card">
      <h3>操作日志（点赞收藏提问上传——AOP 切面自动记录，不手埋）</h3>
      <div class="form-row">
        <select v-model="opAction" @change="opPager.go(1)">
          <option value="">全部操作类型</option>
          <option v-for="a in opActions" :key="a" :value="a">{{ a }}</option>
        </select>
        <span class="hint">共 {{ opPager.total.value }} 条</span>
      </div>
      <!-- 跨页排序：sortable="custom" + @sort-change 传参后端（数据库层 ORDER BY，翻页不丢） -->
      <el-table
        :data="opPager.list.value"
        border
        stripe
        size="small"
        empty-text="暂无操作日志（登录后点个赞/提个问再回来看）"
        :default-sort="{ prop: 'createdAt', order: 'descending' }"
        @sort-change="onOpSortChange"
      >
        <el-table-column prop="id" label="ID" width="80" sortable="custom" />
        <el-table-column label="用户" min-width="110">
          <template #default="{ row }">{{ row.username || row.userId }}</template>
        </el-table-column>
        <el-table-column prop="action" label="操作" min-width="120" sortable="custom">
          <template #default="{ row }"><code>{{ row.action }}</code></template>
        </el-table-column>
        <el-table-column label="对象" min-width="120">
          <template #default="{ row }">
            {{ row.targetType }}{{ row.targetId ? `#${row.targetId}` : '' }}
          </template>
        </el-table-column>
        <el-table-column label="URI" min-width="220" show-overflow-tooltip>
          <template #default="{ row }">{{ row.method }} {{ row.uri }}</template>
        </el-table-column>
        <el-table-column prop="ip" label="IP" width="130" sortable="custom" />
        <el-table-column
          prop="createdAt"
          label="时间"
          width="170"
          sortable="custom"
          :formatter="(row) => fmtTime(row.createdAt)"
        />
      </el-table>
      <div class="pager">
        <el-pagination
          small
          background
          layout="total, prev, pager, next"
          :total="opPager.total.value"
          :page-size="opPager.size.value"
          :current-page="opPager.page.value"
          @current-change="(p) => opPager.go(p)"
        />
      </div>
    </section>

    <!-- ③ 登录日志：分页 + 成功/失败筛选 -->
    <section v-if="tab === 'logins'" class="card">
      <h3>登录日志（成功失败都记——按 IP 查连续失败即爆破信号）</h3>
      <div class="form-row">
        <select v-model="loginSuccess" @change="loginPager.go(1)">
          <option value="">全部</option>
          <option value="true">仅成功</option>
          <option value="false">仅失败（爆破排查）</option>
        </select>
        <span class="hint">共 {{ loginPager.total.value }} 条</span>
      </div>
      <!-- 跨页排序：同操作日志（sortable="custom" + @sort-change → 后端白名单 ORDER BY） -->
      <el-table
        :data="loginPager.list.value"
        border
        stripe
        size="small"
        empty-text="暂无登录日志（去登录一次，或故意输错密码两次再回来看爆破痕迹）"
        :default-sort="{ prop: 'createdAt', order: 'descending' }"
        @sort-change="onLoginSortChange"
      >
        <el-table-column prop="id" label="ID" width="80" sortable="custom" />
        <el-table-column label="用户名" min-width="110">
          <template #default="{ row }">{{ row.username || row.userId }}</template>
        </el-table-column>
        <el-table-column prop="success" label="结果" width="90" sortable="custom">
          <template #default="{ row }">
            <el-tag :type="row.success ? 'success' : 'danger'" size="small" effect="light">
              {{ row.success ? '成功' : '失败' }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column label="失败原因" min-width="140" show-overflow-tooltip>
          <template #default="{ row }">{{ row.failReason || '—' }}</template>
        </el-table-column>
        <el-table-column label="登录接口 URI" min-width="200" show-overflow-tooltip>
          <template #default="{ row }">{{ row.uri }}</template>
        </el-table-column>
        <el-table-column prop="ip" label="IP" width="130" sortable="custom" />
        <el-table-column label="UA" min-width="200" show-overflow-tooltip>
          <template #default="{ row }">{{ (row.userAgent || '').slice(0, 40) }}</template>
        </el-table-column>
        <el-table-column
          prop="createdAt"
          label="时间"
          width="170"
          sortable="custom"
          :formatter="(row) => fmtTime(row.createdAt)"
        />
      </el-table>
      <div class="pager">
        <el-pagination
          small
          background
          layout="total, prev, pager, next"
          :total="loginPager.total.value"
          :page-size="loginPager.size.value"
          :current-page="loginPager.page.value"
          @current-change="(p) => loginPager.go(p)"
        />
      </div>
    </section>
  </div>
</template>

<style scoped>
.audit-view { max-width: 1080px; margin: 0 auto; }
.tabs { display: flex; gap: 8px; margin: 12px 0; }
.tabs button {
  padding: 8px 16px; border: 1px solid #dbe2ee; background: #f6f8fb; border-radius: 6px; cursor: pointer;
}
.tabs button.active { background: #2f6fed; color: #fff; border-color: #2f6fed; }
.card { background: #fff; border: 1px solid #e3e8f0; border-radius: 8px; padding: 16px 20px; margin-bottom: 16px; }
.card h3 { margin: 8px 0; }
.form-row { display: flex; gap: 8px; flex-wrap: wrap; margin: 8px 0; align-items: center; }
.form-row input, .form-row select { padding: 8px; border: 1px solid #dbe2ee; border-radius: 6px; }
.form-row input { min-width: 240px; }
.form-row button { padding: 8px 16px; background: #2f6fed; color: #fff; border: none; border-radius: 6px; cursor: pointer; }
/* 表格样式交给 el-table（B2 起不再手写 table/th/td），此处只留页面级布局 */
code { background: #f0f4fb; padding: 1px 5px; border-radius: 4px; }
.hint { color: #8a94a6; font-size: 12px; }
.hint.empty { text-align: center; padding: 24px 0; }
/* 视觉美化：日志区由终端风黑底改浅色，
   与全站白卡风格统一——等宽字体保留（日志可读性），错误红/警告黄换浅底下可读的深色 */
.log-box {
  background: #f7f9fc; color: #2a3550; border: 1px solid #e3e8f0; border-radius: 8px; padding: 10px 14px;
  font-family: Consolas, monospace; font-size: 12px; max-height: 480px; overflow-y: auto; line-height: 1.7;
}
.log-line { white-space: pre-wrap; word-break: break-all; }
.log-line .lineno { color: #8a94a6; margin-right: 10px; user-select: none; }
.log-line.lv-error { color: #c5221f; background: #fdeceb; border-radius: 3px; }
.log-line.lv-warn { color: #9a6b00; background: #fdf6e3; border-radius: 3px; }
.banner { padding: 8px 14px; border-radius: 6px; font-size: 13px; }
.banner.ok { background: #e8f7ee; color: #1fa667; }
.banner.err { background: #fdeceb; color: #d93026; }
.pager { display: flex; justify-content: flex-end; margin-top: 10px; }
</style>
