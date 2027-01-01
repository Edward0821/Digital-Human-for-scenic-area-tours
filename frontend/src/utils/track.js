/**
 * 行为埋点统一上报工具（第十二周任务 B2，契约 v1.4 TRK-1）。
 *
 * 老师原话两条硬约束：
 * 1. 失败不阻塞——埋点永远 try-catch 静默，主流程永不 await 埋点；
 *    页面关闭也要能发出（visibilitychange/pagehide 里走 navigator.sendBeacon）。
 * 2. 与操作日志互为两路，口径别混：审计（谁点了赞）走后端 AOP 操作日志，
 *    画像（哪个景点被看多久）走本埋点 → TRK-1 → Kafka → Flink → Redis。
 *
 * 设计要点：
 * - 批量上报：事件先进内存缓冲，攒够 10 条或 5 秒定时器到期才发一次，
 *   避免每次点击一个请求把 /track 打爆（后端还有 60 次/分·IP 限流兜底）。
 * - 服务端只信自己的时钟（web 安全第 19 关：客户端时间不可信），
 *   ts 仅作客户端排序参考，入库时间以后端为准。
 * - 事件白名单在 track.js 出口就限定（eventType 枚举），脏数据不出客户端。
 */

// ---- 会话标识（匿名游客可用；登录用户后端从 Sa-Token 解 userId，前端只带参考值） ----
const SESSION_KEY = 'track:sessionId'
let sessionId = localStorage.getItem(SESSION_KEY)
if (!sessionId) {
  sessionId = (crypto.randomUUID && crypto.randomUUID()) || String(Date.now()) + Math.random().toString(16).slice(2)
  localStorage.setItem(SESSION_KEY, sessionId)
}

/** 事件类型白名单（expose/click/stay/like/favorite 见契约 B2 口径，ask=提问事件，unlike=取消点赞；
 *  like/unlike/favorite 与操作日志双路分记） */
const EVENT_TYPES = ['expose', 'click', 'stay', 'like', 'unlike', 'favorite', 'ask']

// ---- 批量缓冲 ----
const FLUSH_SIZE = 10
const FLUSH_INTERVAL_MS = 5000
const buffer = []
let flushTimer = null
let flushing = false

function currentUser() {
  try {
    return JSON.parse(localStorage.getItem('dh_user')) || null
  } catch {
    return null
  }
}

/** 入队一条事件；非法事件直接丢弃（白名单外的类型不上报） */
function push(eventType, itemId, stayMs) {
  try {
    if (!EVENT_TYPES.includes(eventType)) return
    buffer.push({
      userId: currentUser()?.userId ?? undefined,
      sessionId,
      itemId: String(itemId ?? '').slice(0, 64),
      eventType,
      ...(stayMs != null ? { stayMs: Math.max(0, Math.round(stayMs)) } : {}),
      ts: Date.now(), // 客户端参考时间；服务端入库一律取服务端时间（第 19 关）
    })
    if (buffer.length >= FLUSH_SIZE) flush()
    else if (!flushTimer) flushTimer = setTimeout(flush, FLUSH_INTERVAL_MS)
  } catch {
    /* 埋点绝不影响业务 */
  }
}

/** 把缓冲区批量发往 TRK-1。sendBeacon 优先（页面关闭时也可靠发出且不阻塞） */
function flush() {
  try {
    clearTimeout(flushTimer)
    flushTimer = null
    if (!buffer.length || flushing) return
    // 快照后立刻清缓冲：发送期间新事件进新一批，不会丢也不会重
    const events = buffer.splice(0, buffer.length)
    const payload = JSON.stringify({ events })
    flushing = true
    // fetch 走主通道（带 Accept 头），beacon 只在页面即将卸载时用
    fetch('/api/v1/track', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: payload,
      keepalive: true, // 页面卸载后请求仍可完成
    })
      .catch(() => {}) // TRK-1 后端未上线/失败：静默，202/失败都不提示
      .finally(() => (flushing = false))
  } catch {
    /* 静默 */
  }
}

/** 页面关闭/切后台兜底：sendBeacon 不等待响应、不受页面卸载影响 */
function flushOnUnload() {
  try {
    if (!buffer.length) return
    const events = buffer.splice(0, buffer.length)
    navigator.sendBeacon && navigator.sendBeacon('/api/v1/track', new Blob([JSON.stringify({ events })], { type: 'application/json' }))
  } catch {
    /* 静默 */
  }
}

if (typeof window !== 'undefined') {
  document.addEventListener('visibilitychange', () => {
    // 切到后台视为离开：把停留事件结清 + 兜底发出缓冲
    if (document.visibilityState === 'hidden') {
      stay.stopAll()
      flushOnUnload()
    }
  })
  window.addEventListener('pagehide', flushOnUnload)
}

// ---- 停留时长：进入页面计时，路由离开/隐藏时结算 stay 事件 ----
const stay = {
  _enterAt: null,
  start() {
    this._enterAt = Date.now()
  },
  /** 结算并上报当前停留（ms）；router 守卫离开前调用 */
  stop() {
    if (this._enterAt == null) return
    const ms = Date.now() - this._enterAt
    this._enterAt = null
    // BUG-002 口径统一（闭环）：stay 的 itemId 加 route: 前缀区分页面级粒度，
    // 防止路由名与景点级 itemId 混入同一画像 Hash（展示层 normalizeRec 已兜底过滤）
    if (ms > 1000) push('stay', `route:${currentRouteName()}`, ms) // <1s 的误触不计
  },
  stopAll() {
    this.stop()
  },
}

let currentRouteName = () => 'home'

// ============ 对外 API（全异步发即忘，不返回 Promise） ============

/**
 * 初始化：绑定路由停留计时。
 * 在 main.js 调一次；路由每次进入重置停留起点，离开前结算。
 */
export function initTrack(router) {
  try {
    router.beforeEach((to, from) => {
      if (from.matched.length) stay.stop() // 首次导航（from 是起始占位路由）不结算
      currentRouteName = () => to.name || to.path
      stay.start()
      return true
    })
    stay.start()
  } catch {
    /* 静默 */
  }
}

/** 曝光：景点卡片进入视口/页面加载时 */
export function trackExpose(itemId) {
  push('expose', itemId)
}

/** 点击：景点卡片/推荐位被点击；同时记入本机浏览历史（个人中心"最近看过"数据源） */
export function trackClick(itemId) {
  push('click', itemId)
  recordViewed(itemId)
}

// ---- 本机浏览历史（个人中心"最近看过"）：纯 localStorage，与埋点上报互不影响 ----
// 只记真实点击（trackClick）；曝光不记——首页一进来就给 8 张卡上报曝光，记曝光会把
// "最近看过"污染成"最近打开过首页"。route:/qa: 前缀是页面级/提问级 itemId，一律不记。
const VIEWED_KEY = 'scenic:recent-viewed'
const VIEWED_MAX = 12

function recordViewed(itemId) {
  try {
    const s = String(itemId ?? '')
    if (!s || s.startsWith('route:') || s.startsWith('qa:')) return
    let list = []
    try {
      list = JSON.parse(localStorage.getItem(VIEWED_KEY)) || []
    } catch {
      list = []
    }
    list = [{ itemId: s, ts: Date.now() }, ...list.filter((it) => it && it.itemId !== s)]
      .slice(0, VIEWED_MAX)
    localStorage.setItem(VIEWED_KEY, JSON.stringify(list))
  } catch {
    /* localStorage 不可用（隐私模式等）：静默失效 */
  }
}

/** 读本机浏览历史（[{itemId, ts}]，最新在前） */
export function getRecentViewed() {
  try {
    const list = JSON.parse(localStorage.getItem(VIEWED_KEY)) || []
    return Array.isArray(list) ? list.filter((it) => it && it.itemId) : []
  } catch {
    return []
  }
}

/** 清空本机浏览历史 */
export function clearRecentViewed() {
  try {
    localStorage.removeItem(VIEWED_KEY)
  } catch {
    /* 同上，静默 */
  }
}

/** 点赞（画像路，与 AOP 操作日志互为两路） */
export function trackLike(itemId) {
  push('like', itemId)
}

/** 取消点赞（画像路：负向信号，兴趣权重应下降） */
export function trackUnlike(itemId) {
  push('unlike', itemId)
}

/** 收藏（画像路） */
export function trackFavorite(itemId) {
  push('favorite', itemId)
}

/** 提问：ChatView/HomeView 发起提问时（itemId 存问题摘要，供兴趣画像） */
export function trackAsk(question) {
  push('ask', `qa:${String(question || '').slice(0, 48)}`)
}

/** 对外暴露会话 ID：REC-1 推荐接口按 sessionId 取画像（与埋点同一会话口径） */
export function getTrackSessionId() {
  return sessionId
}
