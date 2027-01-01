<script setup>
/**
 * 首页（第十三周追加任务二改造）：
 * - 热门景点卡片：数据从硬编码数组切真 → SPOT-1 分页接口（取前 8 条展示），
 *   itemId 由前端代号（ldf-buddha 等）切换为 spot_id（scenic_spot.id，字符串防 2^53），
 *   ⚠️ 埋点/点赞/画像的 itemId 随之同源化，切换时机群里对齐（追加一协调点）
 * - 卡片点击进详情：SPOT-2 详情弹层（intro/history/culture），弹层内"去问问数字人"跳 /chat
 * - 行为埋点保持：expose 曝光 / click 点击 / like 点赞——画像路；
 *   点赞的审计路走后端 AOP 操作日志，两路口径不混
 * - "猜你想看"推荐位：定时器每 30s 调 REC-1 推荐接口（Flink 画像），
 *   没数据就隐藏整个卡片（不能显示空壳）；Flink 未上线前接口空数组 → 自动隐藏
 * - 停留时长由 utils/track.js 的路由守卫统一结算（stay 事件），此处不重复埋
 */
import { onMounted, onUnmounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import { http } from '../api/http'
import { fetchSpots, fetchSpotDetail } from '../api/spot'
import { getTrackSessionId, trackAsk, trackClick, trackExpose, trackLike, trackUnlike } from '../utils/track'
import { coverStyle } from '../utils/cover'

const router = useRouter()
const question = ref('')

// ---- 热门景点卡片（SPOT-1 真数据；接口不可达时用内置兜底数组保证页面不空壳） ----
// ref 包一层：liked 状态要驱动按钮重渲染（普通数组改动不触发视图更新）
// 兜底数组仅在 SPOT-1 请求失败时展示（后端未起/断网）， itemId 仍是老代号——
// 口径：兜底是演示降级不是假数据口径，群里对齐过；接口正常时永远渲染真数据
const FALLBACK_SPOTS = [
  { itemId: 'ldf-buddha', name: '乐山大佛', desc: '通高 71 米，世界最高大古代弥勒石刻坐像' },
  { itemId: 'lingyun-temple', name: '凌云寺', desc: '大佛头部右侧的千年古刹' },
  { itemId: 'wuyou-temple', name: '乌尤寺', desc: '乌尤山上的唐代名寺' },
  { itemId: 'mahao-caves', name: '麻浩崖墓', desc: '东汉崖墓博物馆' },
  { itemId: 'lingbao-pagoda', name: '灵宝塔', desc: '凌云山巅的唐代砖塔' },
  { itemId: 'boat-view', name: '游船观佛', desc: '江上远观大佛全貌与三江汇流' },
]
const spots = ref([])
const usingFallback = ref(false)

/** SPOT-1 列表 → 卡片模型（itemId = spot_id 字符串，desc 取 intro） */
function toCard(item) {
  return { itemId: item.spot_id, name: item.name, desc: item.intro || '', liked: false }
}

async function loadSpots() {
  try {
    const data = await fetchSpots({ page: 1, size: 8 })
    spots.value = (data.list || []).map(toCard)
    usingFallback.value = false
  } catch {
    spots.value = FALLBACK_SPOTS.map((s) => ({ ...s, liked: false }))
    usingFallback.value = true
  }
}

function enterHome() {
  // 卡片曝光：进入首页即上报（Flink 画像的"看过什么"信号）
  for (const s of spots.value) trackExpose(s.itemId)
}

// ---- 景点详情弹层（SPOT-2） ----
const detailVisible = ref(false)
const detailLoading = ref(false)
const detail = ref(null)

async function openDetail(s) {
  trackClick(s.itemId)
  detailVisible.value = true
  detail.value = { name: s.name, intro: s.desc, history: null, culture: null } // 先渲染卡片已知信息
  detailLoading.value = true
  try {
    detail.value = await fetchSpotDetail(s.itemId)
  } catch {
    // 详情拉取失败：保留列表已知信息展示，不阻塞（游客仍可继续提问）
  } finally {
    detailLoading.value = false
  }
}

function askDetail() {
  const q = detail.value ? `介绍一下${detail.value.name}` : ''
  router.push({ path: '/chat', query: q ? { q } : {} })
}

// ---- 猜你想看（REC-1，30s 轮询；无画像/接口未上线 → 空数组 → 隐藏空壳） ----
const recommends = ref([])
let recTimer = null

function normalizeRec(list) {
  // 兼容两种出参：[{itemId,score}] 数组 或 ["itemId"] 字符串数组
  // BUG-002（展示层过滤）：画像里混有页面级 itemId（stay 事件用路由名，如 "search"），
  // 只保留能映射到景点列表的条目，非景点 itemId 不上推荐位（口径统一方案本周稍后做）
  const known = new Set(spots.value.map((s) => s.itemId))
  return (list || [])
    .map((it) => (typeof it === 'string' ? { itemId: it } : it))
    .filter((it) => it && it.itemId)
    .filter((it) => known.has(it.itemId))
    .slice(0, 6)
}

async function loadRecommends() {
  try {
    const { data: res } = await http.get('/recommend', {
      params: { sessionId: getTrackSessionId(), size: 6 },
    })
    // 兼容两种出参：契约摘录的 {list:[...]} 包装 或 直接数组 [{itemId,score}]
    recommends.value = normalizeRec(res.data?.list ?? res.data)
  } catch {
    recommends.value = [] // 失败静默：推荐位直接隐藏，绝不阻塞首页
  }
}

function startRecTimer() {
  loadRecommends()
  recTimer = setInterval(loadRecommends, 30000) // 每 30s 刷新推荐（配合画像更新）
}

function gotoChat(itemId) {
  trackClick(itemId)
  router.push({ path: '/chat', query: {} })
}

async function likeSpot(s) {
  if (s.liking) return // 防连点
  s.liking = true
  const next = !s.liked
  try {
    // 审计路：点赞/取消走后端写接口（SPOT-3/4）——AOP 切面落操作日志 + Redis Set 持久化点赞态
    if (next) {
      await http.post(`/scenic-spots/${s.itemId}/like`, null, {
        params: { sessionId: getTrackSessionId() },
      })
    } else {
      await http.delete(`/scenic-spots/${s.itemId}/like`, {
        params: { sessionId: getTrackSessionId() },
      })
    }
    s.liked = next // 服务端成功才切状态（失败保持原态，见 catch）
    if (next) trackLike(s.itemId) // 画像路：与审计路双路分记，口径不混
    else trackUnlike(s.itemId)
  } catch {
    // 点赞失败要可见（这是主业务，与埋点的静默不同）：按钮抖回原态
    s.liked = false
  } finally {
    s.liking = false
  }
}

async function loadLikes() {
  // 恢复"已赞"状态（刷新不丢）：SPOT-5 返回当前主体赞过的 itemId 集合
  try {
    const { data: res } = await http.get('/scenic-spots/likes', {
      params: { sessionId: getTrackSessionId() },
    })
    const likedSet = new Set(res.data?.list || [])
    for (const s of spots.value) s.liked = likedSet.has(s.itemId)
  } catch {
    /* 接口未就绪/失败：默认未赞，不阻塞首页 */
  }
}

function send() {
  if (!question.value.trim()) return
  trackAsk(question.value)
  router.push({ path: '/chat', query: { q: question.value.trim() } })
}

onMounted(async () => {
  await loadSpots() // 先拿真卡片，再上报曝光/恢复点赞（itemId 才有值）
  enterHome()
  startRecTimer()
  loadLikes() // 恢复已赞状态（刷新不丢，SPOT-5）
})
onUnmounted(() => clearInterval(recTimer))
</script>

<template>
  <section class="home">
    <header class="hero">
      <h1>景区导览 · 游客问答</h1>
      <p class="desc">
        支持文字、语音提问与拍照识景，回答由本地知识库检索增强保证准确性。
      </p>
    </header>

    <div class="ask-box">
      <input
        v-model="question"
        type="text"
        placeholder="例如：这个景点有什么历史故事？"
        @keyup.enter="send"
      />
      <button @click="send">发送</button>
    </div>

    <!-- 猜你想看：REC-1 推荐位（空数组/失败自动隐藏，不显示空壳） -->
    <div v-if="recommends.length" class="rec-card">
      <h3>猜你想看 <small class="rec-hint">—— 每 30 秒按你的浏览画像刷新（Flink 兴趣计算）</small></h3>
      <div class="rec-list">
        <button v-for="r in recommends" :key="r.itemId" class="rec-item" @click="gotoChat(r.itemId)">
          {{ spots.find((s) => s.itemId === r.itemId)?.name || r.itemId }}
        </button>
      </div>
    </div>

    <!-- 热门景点卡片：SPOT-1 真数据，点击进 SPOT-2 详情弹层（曝光已在 mounted 上报） -->
    <div class="spots">
      <h3>热门景点</h3>
      <p v-if="usingFallback" class="fallback-hint">
        景点接口暂不可达，以下为降级展示——启动后端后自动恢复真数据。
      </p>
      <div class="spot-grid">
        <div v-for="s in spots" :key="s.itemId" class="spot-card" @click="openDetail(s)">
          <div class="spot-cover" :style="coverStyle(s.itemId)" aria-hidden="true"></div>
          <div class="spot-body">
            <div class="spot-name">{{ s.name }}</div>
            <div class="spot-desc">{{ s.desc }}</div>
            <button class="spot-like" :class="{ liked: s.liked }" @click.stop="likeSpot(s)">
              {{ s.liked ? '❤ 已赞' : '♡ 点赞' }}
            </button>
          </div>
        </div>
      </div>
    </div>

    <!-- 景点详情弹层：SPOT-2（intro / history / culture，文案源自官方语料） -->
    <div v-if="detailVisible" class="detail-mask" @click.self="detailVisible = false">
      <div class="detail-dialog">
        <button class="detail-close" @click="detailVisible = false">×</button>
        <h3>{{ detail?.name }}</h3>
        <p v-if="detailLoading" class="detail-loading">加载中…</p>
        <template v-else-if="detail">
          <section v-if="detail.intro">
            <h4>简介</h4>
            <p>{{ detail.intro }}</p>
          </section>
          <section v-if="detail.history">
            <h4>历史沿革</h4>
            <p>{{ detail.history }}</p>
          </section>
          <section v-if="detail.culture">
            <h4>文化特色</h4>
            <p>{{ detail.culture }}</p>
          </section>
          <p v-if="!detail.intro && !detail.history && !detail.culture" class="detail-loading">
            暂无详情内容
          </p>
        </template>
        <button class="detail-ask" @click="askDetail">去问问数字人</button>
      </div>
    </div>
  </section>
</template>

<style scoped>
.home {
  max-width: 920px;
  margin: 0 auto;
}

/* hero：渐变大标题 + 玻璃感副标（与导航/搜索页同一色系） */
.hero { margin: 10px 0 4px; }
.hero h1 {
  margin: 0;
  font-size: 30px;
  letter-spacing: 1px;
  background: linear-gradient(100deg, var(--brand) 15%, #2e9e6b 85%);
  -webkit-background-clip: text;
  background-clip: text;
  color: transparent;
}
.hero .desc { color: var(--ink-2); margin: 8px 0 0; }

/* ask-box：胶囊输入框 + 渐变按钮，聚焦时整条发光 */
.ask-box {
  display: flex;
  gap: 10px;
  margin: 22px 0 28px;
}
.ask-box input {
  flex: 1;
  padding: 13px 18px;
  font-size: 14px;
  border: 1px solid var(--card-border);
  border-radius: 999px;
  background: rgba(255, 255, 255, 0.9);
  color: var(--ink);
  outline: none;
  transition: border-color 0.15s, box-shadow 0.15s;
}
.ask-box input:focus {
  border-color: var(--brand);
  box-shadow: 0 0 0 4px rgba(47, 111, 237, 0.14);
}
.ask-box button {
  padding: 12px 28px;
  border: none;
  border-radius: 999px;
  background: linear-gradient(135deg, var(--brand), #5a8cf5);
  color: #fff;
  font-weight: 600;
  cursor: pointer;
  box-shadow: 0 4px 14px rgba(47, 111, 237, 0.32);
  transition: transform 0.15s, box-shadow 0.15s;
}
.ask-box button:hover { transform: translateY(-1px); box-shadow: 0 6px 18px rgba(47, 111, 237, 0.4); }

/* 猜你想看：推荐 chip */
.rec-card {
  border: 1px solid rgba(47, 111, 237, 0.14);
  background: rgba(255, 255, 255, 0.72);
  border-radius: var(--radius);
  padding: 14px 18px;
  margin-bottom: 24px;
  box-shadow: var(--shadow-card);
}
.rec-card h3 { margin: 0 0 10px; color: var(--ink); }
.rec-hint { font-size: 12px; color: var(--ink-2); font-weight: normal; }
.rec-list { display: flex; gap: 8px; flex-wrap: wrap; }
.rec-item {
  padding: 7px 14px; border: 1px solid rgba(47, 111, 237, 0.24); background: #fff; color: var(--brand);
  border-radius: 999px; cursor: pointer; font-size: 13px;
  transition: background 0.15s, color 0.15s, transform 0.15s;
}
.rec-item:hover { background: var(--brand); color: #fff; transform: translateY(-1px); }

.spots h3 { margin: 8px 0 14px; color: var(--ink); }
.spot-grid {
  display: grid; grid-template-columns: repeat(auto-fill, minmax(220px, 1fr)); gap: 16px;
  margin-bottom: 28px;
}
/* 卡片：上图（渐变封面）下文，hover 浮起 */
.spot-card {
  border: 1px solid var(--card-border); border-radius: var(--radius); overflow: hidden;
  cursor: pointer; background: var(--card-bg); box-shadow: var(--shadow-card);
  transition: transform 0.18s, box-shadow 0.18s;
  display: flex; flex-direction: column;
}
.spot-card:hover { transform: translateY(-4px); box-shadow: var(--shadow-hover); }
.spot-cover { height: 96px; flex-shrink: 0; }
.spot-body { padding: 12px 14px 14px; display: flex; flex-direction: column; flex: 1; }
.spot-name { font-weight: 700; margin-bottom: 6px; color: var(--ink); }
.spot-desc {
  font-size: 12px; color: var(--ink-2); margin-bottom: 12px; line-height: 1.6; flex: 1;
  display: -webkit-box; -webkit-line-clamp: 2; -webkit-box-orient: vertical; overflow: hidden;
}
.spot-like {
  align-self: flex-start;
  padding: 5px 14px; font-size: 12px; border: 1px solid rgba(217, 48, 38, 0.35); background: #fff;
  color: #d93026; border-radius: 999px; cursor: pointer;
  transition: background 0.15s, color 0.15s;
}
.spot-like:hover { background: rgba(217, 48, 38, 0.08); }
.spot-like.liked { background: #d93026; color: #fff; }

.fallback-hint { font-size: 12px; color: #b0700f; margin: -6px 0 10px; }

/* 详情弹层：圆角加大 + 呼吸阴影 */
.detail-mask {
  position: fixed; inset: 0; background: rgba(20, 30, 50, .45);
  backdrop-filter: blur(3px);
  display: flex; align-items: center; justify-content: center; z-index: 50;
}
.detail-dialog {
  position: relative; width: min(560px, 92vw); max-height: 78vh; overflow: auto;
  background: #fff; border-radius: 18px; padding: 22px 24px; box-shadow: 0 8px 30px rgba(0,0,0,.2);
}
.detail-dialog h3 { margin: 0 0 10px; color: var(--ink); }
.detail-dialog h4 { margin: 12px 0 4px; font-size: 14px; color: var(--brand); }
.detail-dialog p { font-size: 13px; line-height: 1.7; color: var(--ink-2); margin: 0; }
.detail-loading { color: #99a; }
.detail-close {
  position: absolute; top: 12px; right: 14px; border: none; background: none;
  font-size: 22px; color: #99a; cursor: pointer; line-height: 1;
}
.detail-ask {
  margin-top: 16px; padding: 9px 22px; border: none; border-radius: 999px;
  background: linear-gradient(135deg, var(--brand), #5a8cf5); color: #fff; font-weight: 600;
  cursor: pointer; box-shadow: 0 4px 14px rgba(47, 111, 237, 0.3);
  transition: transform 0.15s;
}
.detail-ask:hover { transform: translateY(-1px); }
</style>
