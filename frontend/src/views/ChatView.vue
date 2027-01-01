<script setup>
/**
 * 实时聊天页（第十一周任务 B1）——游客与数字人的 WS 实时问答。
 *
 * 契约（接口文档 v1.3，组员 A 后端已实现 feat/ws-backend）：
 * - WS 端点 /ws/qa?sessionId=<uuid>[&token=...]（握手即鉴权：匿名游客允许，带了无效 token 才拒绝）
 * - C→S chat {clientId, text}；S→C ack {clientId, seq}；S→C answer {seq, question, answer, latencyMs}
 * - 心跳：每 30s 发文本帧 "ping" → 服务端回 "pong"（PPT P07：太长被防火墙回收，太短被当攻击）
 * - seq 规则（PPT P11）：服务端 Redis INCR 发号、会话内严格递增。
 *   seq == lastSeq+1 直接插入；seq > lastSeq+1 先展示再补拉；seq <= lastSeq 丢弃。
 *   不用时间戳排序——两台手机时钟不同步必乱序（老师课上点名的追问）。
 * - HTTP 补拉兜底（PPT P12"推是加速，拉是兜底"）：连接建立后 + 收到空洞 seq 时调
 *   GET /api/v1/qa/sync?sessionId=&afterSeq= → {messages[], lastSeq}
 * - lastSeq 存 localStorage（key 按 sessionId 区分），刷新页面/重连后从断点继续
 * - 渲染前显式 HTML 转义（PPT P16 防 XSS——AI 生成代码最常见漏洞）
 */
import { nextTick, onMounted, onUnmounted, ref } from 'vue'
import { useRoute } from 'vue-router'
import { http } from '../api/http'
import { getToken } from '../api/auth'
import { trackAsk, trackClick } from '../utils/track'
import DigitalHumanPanel from '../components/DigitalHumanPanel.vue' // DH-6 数字人展示位（2D 形象 + speechSynthesis 播报）

const route = useRoute()

// ============ 会话标识 ============
// sessionId 持久化：刷新/重连后 lastSeq 游标才能对上同一条会话
const SESSION_KEY = 'chat:sessionId'
let sessionId = localStorage.getItem(SESSION_KEY)
if (!sessionId) {
  sessionId = (crypto.randomUUID && crypto.randomUUID()) || String(Date.now()) + Math.random().toString(16).slice(2)
  localStorage.setItem(SESSION_KEY, sessionId)
}
// clientId = sessionId:本地自增（PPT P10 去重锚点：由客户端生成，
// 重发同一条时 clientId 不变，服务端 SETNX/唯一键两层拦截）
const CLIENTNO_KEY = `chat:clientNo:${sessionId}`
let clientNo = Number(localStorage.getItem(CLIENTNO_KEY) || 0)

// ============ 消息状态 ============
// { role:'user'|'bot', text, status:'sending'|'sent'|'failed', clientId?, seq?, latencyMs?, recordId?, rated? }
// recordId：QA-2 评价闭环（部署实测 12-21 补）——answer 帧/补拉/历史分页都带，
// 凭它调 POST /qa/records/{id}/feedback 打好评/差评；rated：本条已评价（GOOD/BAD）
const messages = ref([])
const dhPanel = ref(null) // 数字人面板实例：AI 回复到达时调 speak() 语音播报（DH-6）
const lastSeq = Number(localStorage.getItem(`chat:lastSeq:${sessionId}`) || 0)
const seenSeqs = new Set() // 已入列的 seq（去重：补拉与推送可能撞同一条）
let lastSeqCur = lastSeq

function saveLastSeq(v) {
  lastSeqCur = v
  localStorage.setItem(`chat:lastSeq:${sessionId}`, String(v))
}

// ============ WS 连接管理 ============
const wsState = ref('connecting') // connecting | open | closed
let ws = null
let heartbeatTimer = null
let retry = 0 // 指数退避计数
let reconnectTimer = null

function connect() {
  clearTimeout(reconnectTimer)
  const proto = location.protocol === 'https:' ? 'wss' : 'ws'
  // token 可选参数：登录态带给服务端握手校验；匿名游客不带（PPT P16 握手即鉴权）
  const token = getToken()
  const url = `${proto}://${location.host}/ws/qa?sessionId=${sessionId}${token ? `&token=${encodeURIComponent(token)}` : ''}`
  wsState.value = 'connecting'
  ws = new WebSocket(url)

  // onopen（PPT 坑点第 1/2 条：心跳与退避必须成对出现）
  ws.onopen = () => {
    wsState.value = 'open'
    retry = 0 // ① 重置退避计数
    startHeartbeat() // ② 启动 30s 心跳
    syncPull('连接建立') // ③ 补拉兜底（推是加速，拉是兜底）
    loadLatest() // ④ 初始历史恢复：拉最新一页（卡 B-1 修正——消息列表不持久化，返回页面必须重拉）
  }

  ws.onmessage = (ev) => {
    // 心跳响应兼容纯文本 "pong" 与 JSON {"type":"pong"}（与后端实现一致）
    if (ev.data === 'pong') return
    let frame
    try {
      frame = JSON.parse(ev.data)
    } catch {
      return // 非法帧忽略
    }
    if (frame.type === 'ack') onAck(frame)
    else if (frame.type === 'answer') onAnswer(frame)
  }

  ws.onclose = () => {
    wsState.value = 'closed'
    stopHeartbeat()
    // 指数退避重连：1s → 2s → 4s → … 上限 30s（Console 可见退避节奏）
    const delay = Math.min(1000 * 2 ** retry++, 30000)
    console.warn(`[chat] 连接断开，${delay}ms 后第 ${retry} 次重连`)
    reconnectTimer = setTimeout(connect, delay)
  }
  ws.onerror = () => ws && ws.close()
}

function startHeartbeat() {
  stopHeartbeat()
  heartbeatTimer = setInterval(() => {
    if (ws && ws.readyState === WebSocket.OPEN) ws.send('ping')
  }, 30000)
}
function stopHeartbeat() {
  clearInterval(heartbeatTimer)
  heartbeatTimer = null
}

// ============ HTTP 补拉（游标兜底） ============
let syncing = false
async function syncPull(reason) {
  if (syncing) return
  syncing = true
  try {
    const { data: res } = await http.get('/qa/sync', {
      params: { sessionId, afterSeq: lastSeqCur },
    })
    const list = res.data?.messages || []
    for (const m of list) applyAnswer(m, true)
    if (res.data?.lastSeq > lastSeqCur) saveLastSeq(res.data.lastSeq)
    if (list.length) scrollBottom()
    console.log(`[chat] 补拉（${reason}）：${list.length} 条，游标推进到 ${lastSeqCur}`)
  } catch (e) {
    console.warn(`[chat] 补拉失败（${reason}）：`, e.message)
  } finally {
    syncing = false
  }
}

// ============ 卡 B-1：向上翻加载更早历史（QA-3 分页，复用 seenSeqs 去重） ============
// 口径修正（组长复核）：历史分页状态【只存内存】——消息列表本身不持久化，
// "翻到底"标记持久化会导致返回页面后按钮永久消失、历史再也进不来（BUG：B-1-001）。
// 进页面自动拉最新一页历史恢复上下文，historyDone 由该次响应的 has_more 推导。
// 去重口径：同一轮问答在历史表与实时推送/补拉里都会出现，seenSeqs 统一拦截；
// seq 为 NULL 的旧 HTTP 问答行（WS 上线前的记录）按任务卡口径跳过。
const historyLoading = ref(false)
const historyDone = ref(false) // 只存内存：每次进页面重新由 has_more 推导
let historyPage = 0 // 已加载的历史页数（0=未开始；第 1 页=最新一页往回翻）

async function fetchHistoryPage() {
  const { data: res } = await http.get('/qa/records', {
    params: { sessionId, page: historyPage, size: 20 },
  })
  const d = res.data || {}
  // seq 为空跳过 + seenSeqs 去重，剩余按 seq 升序插到消息列表顶部
  const rows = (d.list || [])
    .filter((r) => r.seq != null && !seenSeqs.has(r.seq))
    .sort((a, b) => a.seq - b.seq)
  const pairs = []
  for (const r of rows) {
    seenSeqs.add(r.seq)
    pairs.push(
      { role: 'user', text: r.question, status: 'sent', seq: r.seq, clientId: null },
      { role: 'bot', text: r.answer, seq: r.seq, latencyMs: r.latencyMs, recordId: r.id, rated: r.satisfaction || null },
    )
  }
  if (pairs.length) messages.value.unshift(...pairs)
  historyDone.value = d.has_more === false
  // 历史页含本会话最新 seq → 把同步游标推进到最新，避免补拉重复（补拉侧 seenSeqs 双保险）
  if (rows.length) {
    const maxSeq = Math.max(...rows.map((r) => r.seq))
    if (maxSeq > lastSeqCur) saveLastSeq(maxSeq)
  }
  return pairs.length
}

/** 进页面自动恢复：拉最新一页历史（有历史恢复上下文；无历史 has_more=false → 按钮不出现） */
async function loadLatest() {
  if (historyLoading.value) return
  historyLoading.value = true
  try {
    historyPage = 1
    const added = await fetchHistoryPage()
    scrollBottom()
    console.log(`[chat] 初始历史第 1 页：新增 ${added / 2} 轮问答，has_more=${!historyDone.value}`)
  } catch (e) {
    historyPage = 0 // 失败复位游标，按钮保留可重试
    console.warn('[chat] 初始历史加载失败：', e.message)
  } finally {
    historyLoading.value = false
  }
}

async function loadEarlier() {
  if (historyLoading.value || historyDone.value) return
  historyLoading.value = true
  const box = document.querySelector('.chat-box')
  const prevHeight = box?.scrollHeight || 0
  try {
    historyPage++
    const added = await fetchHistoryPage()
    // 滚动锚点：插顶后把滚动条下移同样的高度——用户视角停在原消息上（不闪跳）
    await nextTick()
    if (box) box.scrollTop += box.scrollHeight - prevHeight
    console.log(`[chat] 历史第 ${historyPage} 页：去重后新增 ${added / 2} 轮问答`)
  } catch (e) {
    historyPage-- // 失败回退游标，允许重试同一页
    console.warn('[chat] 历史加载失败：', e.message)
  } finally {
    historyLoading.value = false
  }
}

// ============ 收帧处理 ============
function onAck(frame) {
  const msg = messages.value.find((m) => m.clientId === frame.clientId && m.role === 'user')
  if (msg) {
    msg.status = 'sent' // "发送中" → 对勾（PPT P10）
    msg.seq = frame.seq
  }
}

function onAnswer(frame) {
  if (frame.seq <= lastSeqCur) return // <=lastSeq 丢弃（重复推送）
  applyAnswer(frame, false)
  scrollBottom()
  if (frame.seq > lastSeqCur + 1) syncPull('空洞seq') // 有空洞：先展示再补拉
  saveLastSeq(Math.max(lastSeqCur, frame.seq))
}

/** 把一轮问答入列（question+answer 成对）。fromSync=true 时只补不重复、不播报 */
function applyAnswer(m, fromSync = false) {
  if (seenSeqs.has(m.seq)) return
  seenSeqs.add(m.seq)
  // 已有对应用户气泡（ack 后等答案的）→ 挂到它下面；否则整对插入（补拉场景）
  const idx = messages.value.findIndex((u) => u.role === 'user' && u.seq === m.seq)
  const pair = [
    ...(idx === -1 ? [{ role: 'user', text: m.question, status: 'sent', seq: m.seq, clientId: null }] : []),
    { role: 'bot', text: m.answer, seq: m.seq, latencyMs: m.latencyMs, recordId: m.recordId, rated: m.satisfaction || null },
  ]
  if (idx === -1) messages.value.push(...pair)
  else messages.value.splice(idx + 1, 0, pair[0])
  // DH-6 数字人：仅实时回复触发语音播报；补拉的历史消息不重播（刷新续传时避免整段重念）
  if (!fromSync) dhPanel.value?.speak(m.answer)
}

async function scrollBottom() {
  await nextTick()
  const box = document.querySelector('.chat-box')
  if (box) box.scrollTop = box.scrollHeight
}

// ============ QA-2 满意度评价（部署实测 12-21 补：满意度报告页的数据源头） ============
// 游客对回答点 👍/👎 → POST /qa/records/{id}/feedback（匿名按 sessionId 归属，服务端防 IDOR）；
// 重复评价后端 409，前端置灰不可点；失败静默提示不打断聊天
async function rate(recordId, value, msg) {
  if (!recordId || msg.rated) return
  try {
    await http.post(`/qa/records/${recordId}/feedback?sessionId=${encodeURIComponent(sessionId)}`, {
      satisfaction: value,
    })
    msg.rated = value // 成功才置态（GOOD/BAD），按钮随之变已评价
  } catch (e) {
    alert(e.code === 'BIZ_20007' ? '这条已经评价过啦' : '评价失败，请稍后再试')
  }
}

// ============ 发送 ============
const draft = ref('')
const sending = ref(false)

function send(text, viaVoice = false) {
  const t = (text ?? draft.value).trim()
  if (!t || sending.value) return
  if (!ws || ws.readyState !== WebSocket.OPEN) {
    messages.value.push({ role: 'user', text: t, status: 'failed', clientId: null })
    scrollBottom()
    return
  }
  sending.value = true
  trackAsk(t) // 行为埋点（画像路）：提问事件，失败静默不影响发送主流程
  const clientId = `${sessionId}:${++clientNo}`
  localStorage.setItem(CLIENTNO_KEY, String(clientNo))
  messages.value.push({ role: 'user', text: t, status: 'sending', clientId })
  // 追加C 语音全链 G4：语音提问的 chat 帧带 interactionType=VOICE，
  // 服务端透传落 qa_record（QA-1 同款枚举，落库即审计）；文字提问不带该字段（=TEXT 默认）
  const frame = { type: 'chat', clientId, text: t, ...(viaVoice ? { interactionType: 'VOICE' } : {}) }
  ws.send(JSON.stringify(frame))
  draft.value = ''
  scrollBottom()
  setTimeout(() => (sending.value = false), 300) // 简易节流防连点
}

// ============ 语音输入（追加C 语音全链 G4） ============
// 口径（任务文档追加C）：浏览器原生 Web Speech API（SpeechRecognition），零 GPU 零第三方依赖；
// 不支持的浏览器直接隐藏按钮——文字问答功能零影响（降级预案，与 DH-6 同一套口径）。
// 识别流程：点麦克风开始 → 实时中间结果进输入框 → 说完（最终结果）→ 自动走现有发送链路；
// 回答到达后由 DH-6 面板 speak() 播报（ChatView.applyAnswer 已接，无需改动）。
const SR = window.SpeechRecognition || window.webkitSpeechRecognition
const voiceSupported = !!SR // Chrome/Edge 支持；Firefox/Safari 老版本为 false → 按钮隐藏
const voiceState = ref('idle') // idle | listening | error
const voiceHint = ref('') // 识别异常的友好提示（权限拒绝/没听清等），正常时为空
let recognition = null
let voiceFinalSent = false

function toggleVoiceInput() {
  if (voiceState.value === 'listening') {
    recognition && recognition.stop() // 再点一次手动结束
    return
  }
  recognition = new SR()
  recognition.lang = 'zh-CN' // 中文景区问答
  recognition.interimResults = true // 中间结果实时进输入框（用户能看到"正在说的话"）
  recognition.maxAlternatives = 1
  voiceFinalSent = false
  voiceState.value = 'listening'
  draft.value = ''

  recognition.onresult = (ev) => {
    let text = ''
    for (let i = ev.resultIndex; i < ev.results.length; i++) text += ev.results[i][0].transcript
    draft.value = text.trim()
    // 最终结果到达（isFinal）→ 自动发送，串起"说话→转文字→DeepSeek→播报"全链
    if (ev.results[ev.results.length - 1].isFinal && !voiceFinalSent && draft.value) {
      voiceFinalSent = true
      const t = draft.value
      recognition.stop()
      send(t, true)
    }
  }
  recognition.onerror = (ev) => {
    voiceState.value = 'error'
    // not-allowed/service-not-allowed=拒绝麦克风权限；no-speech=没听清
    voiceHint.value = ev.error === 'not-allowed' || ev.error === 'service-not-allowed'
      ? '麦克风权限被拒绝，请在浏览器地址栏允许后重试'
      : ev.error === 'no-speech' ? '没听到说话，请再试一次' : `识别出错（${ev.error}），可改用文字输入`
    setTimeout(() => { voiceState.value = 'idle' }, 2500)
  }
  recognition.onend = () => {
    if (voiceState.value === 'listening') voiceState.value = 'idle' // 正常结束（已自动发送）
  }
  try {
    recognition.start()
  } catch {
    voiceState.value = 'idle' // 已在识别中的重复 start 等异常：直接复位
  }
}

onUnmounted(() => recognition && recognition.abort()) // 离开页面停识别，别占着麦克风

// 首页卡片/推荐位跳转带 ?q= 预填问题：不自动发送（用户确认再发，避免误触发）
onMounted(() => {
  const q = route.query.q
  if (typeof q === 'string' && q.trim()) draft.value = q.trim()
})

// ============ 识景（追加任务 D）：上传/拍摄照片 → 多模态识别 → 一键挂 QA ============
const recoLoading = ref(false)
const fileInput = ref(null)

function pickImage() {
  fileInput.value?.click()
}

async function onImagePicked(e) {
  const file = e.target.files?.[0]
  e.target.value = '' // 允许重复选同一张
  if (!file) return
  // 客户端预校验（与服务端同口径；服务端仍会再校验——前端不可信）
  if (!/\.(jpe?g|png|webp)$/i.test(file.name)) {
    messages.value.push({ role: 'reco', recognized: false, reason: '仅支持 jpg/jpeg/png/webp 图片' })
    scrollBottom()
    return
  }
  if (file.size > 10 * 1024 * 1024) {
    messages.value.push({ role: 'reco', recognized: false, reason: '图片不能超过 10MB' })
    scrollBottom()
    return
  }
  recoLoading.value = true
  messages.value.push({ role: 'reco', recognized: null, reason: '识别中…' })
  scrollBottom()
  try {
    const fd = new FormData()
    fd.append('file', file)
    const { data: res } = await http.post('/qa/recognize', fd)
    const d = res.data || {}
    // 命中景点：上报识景点击进画像闭环（item_id = spot_id，与 SPOT 同源）
    if (d.recognized && d.spot?.spot_id) trackClick(`spot:${d.spot.spot_id}`)
    messages.value.splice(messages.value.findIndex((m) => m.role === 'reco' && m.recognized === null), 1)
    messages.value.push({
      role: 'reco',
      recognized: !!d.recognized,
      spotName: d.spot_name || '',
      confidence: d.confidence ?? 0,
      reason: d.reason || '',
      spot: d.spot || null,
    })
  } catch (err) {
    // 移除"识别中"占位，错误如实显示（主聊天链路不受影响）
    const idx = messages.value.findIndex((m) => m.role === 'reco' && m.recognized === null)
    if (idx >= 0) messages.value.splice(idx, 1)
    messages.value.push({ role: 'reco', recognized: false, reason: err.response?.data?.message || err.message })
  } finally {
    recoLoading.value = false
    scrollBottom()
  }
}

/** 识别卡片上的"问问数字人"：拼 prompt 进现有 WS 聊天链路（send 内部自带 ask 埋点） */
function askSpot(m) {
  const q = m.spot
    ? `我想了解景点「${m.spot.name}」：${m.spot.intro || '它的历史和文化特色'}`
    : `关于「${m.spotName}」你知道多少？`
  send(q)
}

// ============ HTML 转义（PPT P16 防 XSS：AI 生成代码最常见漏洞） ============
const ESC_MAP = { '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }
function esc(s) {
  return String(s).replace(/[&<>"']/g, (c) => ESC_MAP[c])
}

connect()

onUnmounted(() => {
  stopHeartbeat()
  clearTimeout(reconnectTimer)
  if (ws) ws.onclose = null // 手动离开页面不再触发重连
  ws && ws.close()
})
</script>

<template>
  <div class="chat-view">
    <h2 class="page-title">和小导聊聊 · 实时问答</h2>
    <p class="hint">
      会话 <code>{{ sessionId.slice(0, 8) }}…</code>
      <span :class="['dot', wsState]">{{ wsState === 'open' ? '已连接' : wsState === 'connecting' ? '连接中…' : '已断开（自动重连中）' }}</span>
    </p>

    <!-- DH-6 数字人展示位：右侧面板（2D 形象 + 语音播报 + 视频挂载位预留） -->
    <div class="chat-layout">
      <div class="chat-main">
        <div class="chat-box">
          <!-- 卡 B-1：向上翻加载更早历史（QA-3 分页兜底；翻到底后入口持久化隐藏） -->
          <div v-if="!historyDone" class="hist-row">
            <button class="hist-btn" :disabled="historyLoading" @click="loadEarlier">
              {{ historyLoading ? '加载中…' : '↑ 加载更早消息' }}
            </button>
          </div>
          <template v-for="(m, i) in messages" :key="i">
            <!-- 识景结果卡片（追加任务 D）：命中给详情、未命中如实告知 -->
            <div v-if="m.role === 'reco'" class="reco-card" :class="{ ok: m.recognized, bad: m.recognized === false }">
              <template v-if="m.recognized === null">🔍 {{ m.reason }}</template>
              <template v-else-if="m.recognized">
                <div class="reco-title">📷 识别成功：{{ m.spotName }}（置信度 {{ Math.round(m.confidence * 100) }}%）</div>
                <div class="reco-reason">{{ m.reason }}</div>
                <div class="reco-intro" v-if="m.spot?.intro">{{ m.spot.intro }}</div>
                <button class="reco-ask" @click="askSpot(m)">💬 问 AI 导览</button>
              </template>
              <template v-else>
                <div class="reco-title bad">❓ {{ m.spotName ? `识别到「${m.spotName}」但不在景点库` : '未能识别' }}</div>
                <div class="reco-reason">{{ m.reason }}</div>
              </template>
            </div>
            <!-- 普通 WS 问答气泡 -->
            <div v-else :class="['line', m.role]">
              <div :class="['bubble', m.role]">
                <!-- 渲染前显式 HTML 转义（PPT P16 防 XSS） -->
                <span v-html="esc(m.text)"></span>
                <em v-if="m.latencyMs != null" class="latency">{{ m.latencyMs }}ms</em>
              </div>
              <!-- QA-2 评价入口：回答气泡下方 👍/👎（评价后置灰，喂饱满意度报告页） -->
              <div v-if="m.role === 'bot' && m.recordId" class="rate-row">
                <template v-if="m.rated">
                  <span class="rated-tip">{{ m.rated === 'GOOD' ? '✓ 已赞，谢谢反馈' : '✓ 已收到差评反馈' }}</span>
                </template>
                <template v-else>
                  <button class="rate-btn" title="有帮助" @click="rate(m.recordId, 'GOOD', m)">👍</button>
                  <button class="rate-btn" title="没帮助" @click="rate(m.recordId, 'BAD', m)">👎</button>
                </template>
              </div>
              <span v-if="m.role === 'user'" class="status">
                <template v-if="m.status === 'sending'">发送中…</template>
                <template v-else-if="m.status === 'sent'">✓</template>
                <template v-else>✗ 未送达</template>
              </span>
            </div>
          </template>
          <div v-if="!messages.length" class="hint empty">问点什么吧，比如"门票多少钱""缆车几点停运"；也可以📷拍张照片识景</div>
        </div>

        <div class="input-row">
          <!-- 识景入口：隐藏 file input，📷 触发（accept 拍照/相册） -->
          <input ref="fileInput" type="file" accept="image/jpeg,image/png,image/webp" hidden @change="onImagePicked" />
          <button class="cam" :disabled="recoLoading" :title="recoLoading ? '识别中…' : '拍照/上传识景'" @click="pickImage">
            {{ recoLoading ? '⏳' : '📷' }}
          </button>
          <input
            v-model="draft"
            maxlength="500"
            placeholder="输入问题（回车发送，≤500 字）"
            @keyup.enter="send()"
          />
          <!-- 追加C 语音全链：浏览器原生 SpeechRecognition（ASR），不支持则整个按钮隐藏（降级口径） -->
          <button
            v-if="voiceSupported"
            :class="['mic-btn', voiceState]"
            :title="voiceState === 'listening' ? '说完自动发送，再点一次可手动结束' : '点一下说话'"
            @click="toggleVoiceInput()"
          >{{ voiceState === 'listening' ? '🔴 识别中' : '🎙' }}</button>
          <button :disabled="!draft.trim() || sending" @click="send()">发送</button>
        </div>
        <p v-if="voiceHint" class="hint voice-hint">{{ voiceHint }}</p>
      </div>

      <DigitalHumanPanel ref="dhPanel" />
    </div>
  </div>
</template>

<style scoped>
.chat-view { max-width: 1020px; margin: 0 auto; }
/* DH-6：聊天主列 + 数字人面板两栏布局（窄屏自动折行） */
.chat-layout { display: flex; gap: 16px; align-items: flex-start; justify-content: center; flex-wrap: wrap; }
.chat-main { flex: 1 1 480px; min-width: 0; max-width: 760px; }
.hint { color: #8a94a6; font-size: 12px; }
.dot { margin-left: 8px; font-weight: 600; }
.dot.open { color: #1fa667; }
.dot.connecting { color: #f0a020; }
.dot.closed { color: #d93026; }
.chat-box {
  height: 420px; overflow-y: auto; background: #f6f8fb;
  border: 1px solid #e3e8f0; border-radius: 8px; padding: 14px; margin: 10px 0;
}
.line { display: flex; align-items: flex-end; gap: 6px; margin: 8px 0; }
.line.bot { justify-content: flex-start; }
.line.user { justify-content: flex-end; }
.bubble {
  max-width: 70%; padding: 8px 12px; border-radius: 10px; font-size: 14px; line-height: 1.6;
  word-break: break-word; white-space: pre-wrap;
}
.bubble.bot { background: #fff; border: 1px solid #e3e8f0; border-top-left-radius: 2px; }
.bubble.user { background: #2f6fed; color: #fff; border-top-right-radius: 2px; }
.latency { display: block; font-size: 12px; opacity: .75; margin-top: 2px; font-style: normal; }
.status { font-size: 12px; color: #8a94a6; }
/* QA-2 评价入口：bot 气泡下方一行小按钮（评价后置灰文案） */
.rate-row { display: flex; gap: 6px; align-items: center; margin: 2px 0 6px 44px; }
.rate-btn { border: 1px solid #d5deed; background: #fff; border-radius: 6px; padding: 1px 8px; font-size: 13px; cursor: pointer; line-height: 1.4; }
.rate-btn:hover { background: #eef3fb; border-color: #b9c7e0; }
.rated-tip { font-size: 12px; color: #8a94a6; }
.empty { text-align: center; margin-top: 180px; }
/* 卡 B-1：历史分页加载入口 */
.hist-row { text-align: center; margin-bottom: 10px; }
.hist-btn {
  padding: 6px 16px; border: 1px solid #dbe2ee; background: #fff; color: #4a5568;
  border-radius: 6px; cursor: pointer; font-size: 12px;
}
.hist-btn:disabled { opacity: .5; cursor: not-allowed; }
.input-row { display: flex; gap: 8px; }
.input-row input {
  flex: 1; padding: 10px 12px; border: 1px solid #dbe2ee; border-radius: 6px; font-size: 14px;
}
.input-row button {
  padding: 10px 22px; border: none; background: #2f6fed; color: #fff;
  border-radius: 6px; cursor: pointer; font-size: 14px;
}
.input-row button:disabled { opacity: .45; cursor: not-allowed; }
/* 识景：相机按钮 + 结果卡片（追加任务 D） */
.input-row button.cam { padding: 10px 14px; background: #f0f4fb; color: #2f6fed; border: 1px solid #bcd4f5; }
.reco-card {
  max-width: 78%; margin: 10px auto; padding: 10px 14px; border-radius: 8px; font-size: 13px; line-height: 1.6;
  background: #fff; border: 1px solid #e3e8f0; box-shadow: 0 1px 4px rgba(42, 111, 219, .08);
}
.reco-card.ok { border-color: #bcd4f5; background: #f2f7ff; }
.reco-card.bad { border-color: #f2b3ad; background: #fdf3f2; }
.reco-title { font-weight: 600; margin-bottom: 4px; }
.reco-title.bad { color: #d93026; }
.reco-reason { color: #556; margin-bottom: 4px; }
.reco-intro { color: #667; margin-bottom: 8px; white-space: pre-wrap; }
.reco-ask {
  padding: 6px 14px; border: none; background: #2f6fed; color: #fff;
  border-radius: 6px; cursor: pointer; font-size: 13px;
}
/* 追加C 语音麦克风按钮：识别中红色呼吸提示，与发送键视觉区分 */
.mic-btn { padding: 10px 14px; border: 1px solid #dbe2ee; background: #fff; color: #4a5568;
  border-radius: 6px; cursor: pointer; font-size: 14px; }
.mic-btn.listening { border-color: #d93026; color: #d93026; font-weight: 600;
  animation: mic-pulse 1.2s ease-in-out infinite; }
.mic-btn.error { border-color: #f0a020; color: #f0a020; }
@keyframes mic-pulse { 0%,100% { box-shadow: 0 0 0 0 rgba(217,48,38,.25); }
  50% { box-shadow: 0 0 0 6px rgba(217,48,38,0); } }
.voice-hint { margin: -4px 0 8px; color: #f0a020; }
code { background: #f0f4fb; padding: 1px 5px; border-radius: 4px; }
</style>
