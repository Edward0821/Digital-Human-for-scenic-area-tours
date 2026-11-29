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
const opPager = useServerPager(loadOperations)

async function loadOperations() {
  try {
    const { data: res } = await http.get('/admin/logs/operations', {
      params: { page: opPager.page.value, size: opPager.size.value, action: opAction.value || undefined },
    })
    opPager.apply(res.data)
  } catch (e) {
    flash(e.response?.data?.message || e.message, false)
  }
}

// ---- Tab3 登录日志 ----
const loginSuccess = ref('') // '' = 全部；'true' 成功；'false' 失败（爆破审计）
const loginPager = useServerPager(loadLogins)

async function loadLogins() {
  try {
    const { data: res } = await http.get('/admin/logs/logins', {
      params: {
        page: loginPager.page.value,
        size: loginPager.size.value,
        // 契约 success 是布尔参数：'' 全部、'true'/'false' 传布尔
        success: loginSuccess.value === '' ? undefined : loginSuccess.value === 'true',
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
      <table>
        <thead><tr><th>ID</th><th>用户</th><th>操作</th><th>对象</th><th>URI</th><th>IP</th><th>时间</th></tr></thead>
        <tbody>
          <tr v-for="r in opPager.list.value" :key="r.id">
            <td>{{ r.id }}</td>
            <td>{{ r.username || r.userId }}</td>
            <td><code>{{ r.action }}</code></td>
            <td>{{ r.targetType }}{{ r.targetId ? `#${r.targetId}` : '' }}</td>
            <td class="url">{{ r.method }} {{ r.uri }}</td>
            <td>{{ r.ip }}</td>
            <td>{{ fmtTime(r.createdAt) }}</td>
          </tr>
          <tr v-if="!opPager.list.value.length && !opPager.loading.value">
            <td colspan="7" class="empty">暂无操作日志（登录后点个赞/提个问再回来看）</td>
          </tr>
        </tbody>
      </table>
      <div class="pager">
        <button :disabled="opPager.page.value <= 1 || opPager.loading.value" @click="opPager.go(opPager.page.value - 1)">上一页</button>
        <span>第 {{ opPager.page.value }} 页（共 {{ opPager.total.value }} 条）</span>
        <button :disabled="!opPager.hasMore.value || opPager.loading.value" @click="opPager.go(opPager.page.value + 1)">下一页</button>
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
      <table>
        <thead><tr><th>ID</th><th>用户名</th><th>结果</th><th>失败原因</th><th>登录接口 URI</th><th>IP</th><th>UA</th><th>时间</th></tr></thead>
        <tbody>
          <tr v-for="r in loginPager.list.value" :key="r.id">
            <td>{{ r.id }}</td>
            <td>{{ r.username || r.userId }}</td>
            <td><span :class="r.success ? 'tag-ok' : 'tag-bad'">{{ r.success ? '成功' : '失败' }}</span></td>
            <td>{{ r.failReason || '—' }}</td>
            <td class="url">{{ r.uri }}</td>
            <td>{{ r.ip }}</td>
            <td class="url" :title="r.userAgent">{{ (r.userAgent || '').slice(0, 40) }}</td>
            <td>{{ fmtTime(r.createdAt) }}</td>
          </tr>
          <tr v-if="!loginPager.list.value.length && !loginPager.loading.value">
            <td colspan="8" class="empty">暂无登录日志（去登录一次，或故意输错密码两次再回来看爆破痕迹）</td>
          </tr>
        </tbody>
      </table>
      <div class="pager">
        <button :disabled="loginPager.page.value <= 1 || loginPager.loading.value" @click="loginPager.go(loginPager.page.value - 1)">上一页</button>
        <span>第 {{ loginPager.page.value }} 页（共 {{ loginPager.total.value }} 条）</span>
        <button :disabled="!loginPager.hasMore.value || loginPager.loading.value" @click="loginPager.go(loginPager.page.value + 1)">下一页</button>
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
table { width: 100%; border-collapse: collapse; font-size: 13px; }
th, td { border: 1px solid #e3e8f0; padding: 6px 10px; text-align: left; }
th { background: #f0f4fb; }
.url { font-family: Consolas, monospace; font-size: 12px; color: #556; max-width: 260px; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
code { background: #f0f4fb; padding: 1px 5px; border-radius: 4px; }
.hint { color: #8a94a6; font-size: 12px; }
.hint.empty { text-align: center; padding: 24px 0; }
.log-box {
  background: #10141c; color: #cfe3ff; border-radius: 6px; padding: 10px 14px;
  font-family: Consolas, monospace; font-size: 12px; max-height: 480px; overflow-y: auto; line-height: 1.7;
}
.log-line { white-space: pre-wrap; word-break: break-all; }
.log-line .lineno { color: #5a6a82; margin-right: 10px; user-select: none; }
.log-line.lv-error { color: #ff8a80; }
.log-line.lv-warn { color: #ffd479; }
.banner { padding: 8px 14px; border-radius: 6px; font-size: 13px; }
.banner.ok { background: #e8f7ee; color: #1fa667; }
.banner.err { background: #fdeceb; color: #d93026; }
.pager { display: flex; align-items: center; gap: 12px; margin-top: 10px; font-size: 13px; color: #556; }
.pager button { padding: 5px 12px; border: 1px solid #dbe2ee; background: #fff; color: #2f6fed; border-radius: 6px; cursor: pointer; }
.pager button:disabled { opacity: .45; cursor: not-allowed; }
.tag-ok { color: #1fa667; font-weight: 600; }
.tag-bad { color: #d93026; font-weight: 600; }
td.empty { text-align: center; color: #8a94a6; padding: 24px 0; }
</style>
