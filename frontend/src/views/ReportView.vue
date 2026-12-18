<script setup>
/**
 * 满意度报告页（第十五周追加 B RPT-5/6/7）：把 QA-2 评价数据变成可讲的"游客满意度报告"。
 *
 * 组件化口径（docs/前端组件化标准-第7组.md，与数据大屏同款组合方式）：
 * - 只组合既有能力：api/http + api/report（RPT-5/6/7）+ api/dashboard（QA-4 交叉），
 *   页面不写字面量 URL；图表用原生 CSS 柱状（不引 ECharts，与大屏 CSS 方案一致）；
 * - 语义色走全站标准：好评=成功色 #1fa667，差评=危险色 #d93026（大屏圆环的
 *   #2e7d32/#c62828 是存量偏离，按"改到哪迁到哪"原则本页新代码不复制）；
 * - 字号走全站 6 档阶梯（30/20/16/14/13/12）。
 *
 * 数据口径：
 * - 好评率 = GOOD/(GOOD+BAD)（需求 BR-10）；total 只统计已评价记录（QA-2 落库的 GOOD/BAD）；
 * - RPT-5 未上线时自动降级 RPT-4 近 7 天口径（scope='WEEK'，页面标注数据范围，不冒充全量）；
 * - 差评 TopN × QA-4 热门问题交叉：同上热门榜的问题打"热门Top10"标记——
 *   "评价→定位→改进"闭环：差评反复出现又上了热门榜的问题，优先补语料/优化召回。
 *
 * 刷新节奏：报告页是"结论视图"不是"瞬时视图"——进入时拉一次 + 手动刷新，不挂定时器
 * （决策 16 同源精神：自动轮询无决策价值徒增 DB 压力；与大屏 60s 自动刷新的差异在此）。
 *
 * 空态原则（验收条款）：无评价数据显示"暂无"，绝不显示 0% 假数据。
 */
import { computed, onMounted, ref } from 'vue'
import { getSatisfactionSummary, getSatisfactionTrend, getNegativeQuestions } from '../api/report'
import { getHotQuestions } from '../api/dashboard'

const TREND_DAYS = 14
const NEG_LIMIT = 5

const summary = ref(null) // { total, good, bad, goodRate, scope }
const trend = ref(null) // { days, list:[{date, good, bad, total}] }
const negative = ref(null) // { list:[{question, badCount, lastAt}] }
const hotList = ref([])
const loading = ref(true)
const error = ref('')
const lastUpdate = ref('')

const fmt = (n) => Number(n || 0).toLocaleString('zh-CN')

/** 好评率卡口径标注：全量（RPT-5）或降级近 7 天（RPT-4） */
const scopeLabel = computed(() => {
  if (!summary.value) return ''
  return summary.value.scope === 'WEEK'
    ? '近 7 天口径（RPT-5 未上线，RPT-4 降级）'
    : '全量口径（QA-2 全部评价）'
})

/** 差评 × 热门交叉：QA-4 热门榜的问题文本集合 */
const hotQuestions = computed(() => new Set(hotList.value.map((h) => h.question)))

function hasRating() {
  const s = summary.value
  return !!s && (s.good || 0) + (s.bad || 0) > 0
}

function maxTrendVal() {
  const list = trend.value?.list || []
  return Math.max(1, ...list.map((d) => Math.max(d.good || 0, d.bad || 0)))
}

/** 趋势图是否整段无评价：空态显示"暂无"而不是一排 0 高柱 */
function trendHasData() {
  return (trend.value?.list || []).some((d) => (d.total || 0) > 0)
}

/** 三块分开发（与大屏 Promise.allSettled 口径一致）：一块挂了其余照常显示 */
async function load() {
  loading.value = true
  const [sRes, tRes, nRes, hRes] = await Promise.allSettled([
    getSatisfactionSummary(),
    getSatisfactionTrend(TREND_DAYS),
    getNegativeQuestions(NEG_LIMIT),
    getHotQuestions(10),
  ])

  const fails = []
  if (sRes.status === 'fulfilled' && sRes.value) summary.value = sRes.value
  else fails.push('满意度总览')

  if (tRes.status === 'fulfilled' && tRes.value) trend.value = tRes.value
  else fails.push('满意度趋势')

  if (nRes.status === 'fulfilled' && nRes.value) negative.value = nRes.value
  else fails.push('差评问题')

  if (hRes.status === 'fulfilled' && hRes.value?.list) hotList.value = hRes.value.list
  // 热门榜失败不打扰：交叉标记只是增强，缺失时 TopN 照常显示（与大屏热门块降级口径一致）

  error.value = fails.length ? `${fails.join('、')}加载失败，其余区块正常，可点右上角重试` : ''
  if (!fails.length) lastUpdate.value = new Date().toLocaleTimeString('zh-CN', { hour12: false })
  loading.value = false
}

onMounted(load)
</script>

<template>
  <div class="report">
    <div class="report-head">
      <h2>游客满意度报告</h2>
      <div class="report-head-right">
        <span class="report-meta">{{ lastUpdate ? `最近更新 ${lastUpdate}` : '加载中…' }} · 手动刷新</span>
        <button class="btn-refresh" :disabled="loading" @click="load">立即刷新</button>
      </div>
    </div>

    <div v-if="error" class="report-error">{{ error }}</div>

    <!-- 总览四卡：好评率 = GOOD/(GOOD+BAD)（BR-10）；无评价显示"暂无"，不显示 0% 假数据 -->
    <div class="cards">
      <div class="card">
        <div class="card-label">总评价数</div>
        <div class="card-value">{{ summary ? fmt(summary.total) : '—' }}</div>
        <div class="card-hint">已评价记录（GOOD+BAD）</div>
      </div>
      <div class="card">
        <div class="card-label">好评</div>
        <div class="card-value good-text">{{ summary ? fmt(summary.good) : '—' }}</div>
        <div class="card-hint">satisfaction = GOOD</div>
      </div>
      <div class="card">
        <div class="card-label">差评</div>
        <div class="card-value bad-text">{{ summary ? fmt(summary.bad) : '—' }}</div>
        <div class="card-hint">satisfaction = BAD</div>
      </div>
      <div class="card">
        <div class="card-label">好评率</div>
        <div class="card-value">{{ hasRating() ? summary.goodRate + '%' : '暂无' }}</div>
        <div class="card-hint">{{ scopeLabel }}</div>
      </div>
    </div>

    <div v-if="summary?.scope === 'WEEK'" class="scope-note">
      RPT-5 全量聚合接口未上线：当前好评率按"近 7 天"口径降级显示（数据源 RPT-4），接口上线后自动切全量。
    </div>

    <div class="panels">
      <!-- RPT-6 按日满意度趋势：好评/差评双柱（CSS 方案，与大屏柱图同款视觉） -->
      <section class="panel">
        <h3>近 {{ trend?.days || TREND_DAYS }} 天满意度趋势</h3>
        <div class="legend-inline">
          <span><i class="dot good"></i>好评</span>
          <span><i class="dot bad"></i>差评</span>
        </div>
        <div v-if="loading" class="panel-empty">加载中…</div>
        <div v-else-if="!trend" class="panel-hint">
          按日聚合接口（RPT-6）暂不可用——契约已交付后端（见 docs/追加B 交付说明），上线后此区自动出图。
        </div>
        <div v-else-if="!trendHasData()" class="panel-empty">暂无评价数据——游客在聊天页评价后这里自动出图</div>
        <div v-else class="bars">
          <div v-for="d in trend.list" :key="d.date" class="bar-col">
            <div class="bar-pair">
              <div class="bar-track">
                <div class="bar-fill good" :style="{ height: ((d.good || 0) / maxTrendVal() * 100) + '%' }"></div>
              </div>
              <div class="bar-track">
                <div class="bar-fill bad" :style="{ height: ((d.bad || 0) / maxTrendVal() * 100) + '%' }"></div>
              </div>
            </div>
            <span class="bar-num">{{ d.total ? `${d.good}/${d.bad}` : '—' }}</span>
            <span class="bar-date">{{ String(d.date || '').slice(5) }}</span>
          </div>
        </div>
      </section>

      <!-- RPT-7 差评问题 TopN × QA-4 热门交叉："评价→定位→改进"的管理视角 -->
      <section class="panel">
        <h3>差评问题 Top{{ NEG_LIMIT }}（关联热门问题交叉）</h3>
        <div v-if="loading" class="panel-empty">加载中…</div>
        <div v-else-if="!negative" class="panel-hint">
          差评聚合接口（RPT-7）暂不可用——契约已交付后端（见 docs/追加B 交付说明），上线后此区自动出榜。
        </div>
        <div v-else-if="!negative.list.length" class="panel-empty">暂无差评记录——继续保持</div>
        <ol v-else class="neg-list">
          <li v-for="(item, idx) in negative.list" :key="item.question">
            <span class="neg-rank" :class="'r' + (idx + 1)">{{ idx + 1 }}</span>
            <span class="neg-q" :title="item.question">{{ item.question }}</span>
            <span v-if="hotQuestions.has(item.question)" class="neg-badge">热门Top10</span>
            <span class="neg-count">{{ item.badCount }}</span>
          </li>
        </ol>
      </section>
    </div>

    <section class="panel notes">
      <h3>口径说明</h3>
      <ul>
        <li>好评率 = GOOD / (GOOD+BAD)（需求 BR-10）；评价源 QA-2，未评价记录不计入总数。</li>
        <li>RPT-5/6/7 为追加 B 新增聚合契约，后端上线前本页自动降级/空态：总览降级 RPT-4（近 7 天并标注），趋势与差评 TopN 显示待上线提示——不显示 0% 假数据。</li>
        <li>差评 TopN 与 QA-4 热门问题交叉：同时上榜的问题优先补语料/优化召回，形成"评价→定位→改进"闭环。</li>
        <li>刷新：进入页面拉取一次 + 手动刷新；报告页看结论不看瞬时，不自动轮询（决策 16 同源口径）。</li>
      </ul>
    </section>
  </div>
</template>

<style scoped>
.report { max-width: 1100px; margin: 0 auto; }
.report-head { display: flex; justify-content: space-between; align-items: baseline; margin-bottom: 20px; gap: 16px; flex-wrap: wrap; }
.report-head h2 { font-size: 20px; margin: 0; }
.report-head-right { display: flex; align-items: center; gap: 10px; }
.report-meta { color: #6b7a90; font-size: 13px; }
.btn-refresh { border: 1px solid #e3e8f0; background: #fff; color: #223; border-radius: 6px; padding: 5px 12px; font-size: 13px; cursor: pointer; text-decoration: none; }
.btn-refresh:hover:not(:disabled) { border-color: #2f6fed; color: #2f6fed; }
.btn-refresh:disabled { opacity: .6; cursor: not-allowed; }
.report-error { background: #fdecea; color: #b3261e; padding: 10px 14px; border-radius: 8px; margin-bottom: 16px; }
.scope-note { background: #fff4e5; color: #b26a00; padding: 10px 14px; border-radius: 8px; margin-bottom: 16px; font-size: 13px; }
.cards { display: grid; grid-template-columns: repeat(4, 1fr); gap: 16px; margin-bottom: 20px; }
.card { background: #fff; border: 1px solid #e3e8f0; border-radius: 12px; padding: 18px; }
.card-label { font-size: 13px; color: #6b7a90; }
.card-value { font-size: 30px; font-weight: 500; color: #223; margin: 8px 0; }
.card-value.good-text { color: #1fa667; }
.card-value.bad-text { color: #d93026; }
.card-hint { font-size: 12px; color: #8a94a6; }
.panels { display: grid; grid-template-columns: 2fr 1fr; gap: 16px; }
.panel { background: #fff; border: 1px solid #e3e8f0; border-radius: 12px; padding: 18px; }
.panel h3 { margin: 0 0 16px; font-size: 16px; font-weight: 500; }
.panel-empty { color: #8a94a6; font-size: 13px; padding: 40px 0; text-align: center; }
.panel-hint { background: #fff4e5; color: #b26a00; padding: 14px 16px; border-radius: 8px; font-size: 13px; }
.legend-inline { display: flex; gap: 16px; font-size: 12px; color: #6b7a90; margin-bottom: 12px; }
.legend-inline .dot { display: inline-block; width: 10px; height: 10px; border-radius: 50%; margin-right: 6px; }
.dot.good { background: #1fa667; }
.dot.bad { background: #d93026; }
.bars { display: flex; align-items: flex-end; gap: 10px; height: 200px; }
.bar-col { flex: 1; display: flex; flex-direction: column; align-items: center; height: 100%; }
.bar-pair { flex: 1; display: flex; align-items: flex-end; justify-content: center; gap: 4px; width: 100%; }
.bar-track { width: 16px; height: 100%; display: flex; align-items: flex-end; justify-content: center; }
.bar-fill { width: 100%; min-height: 2px; border-radius: 3px 3px 0 0; }
.bar-fill.good { background: #1fa667; }
.bar-fill.bad { background: #d93026; }
.bar-num { font-size: 12px; color: #6b7a90; margin-top: 4px; }
.bar-date { font-size: 12px; color: #8a94a6; margin-top: 2px; }
.neg-list { list-style: none; margin: 0; padding: 0; }
.neg-list li { display: flex; align-items: center; gap: 10px; padding: 9px 0; border-bottom: 1px solid #eef1f6; font-size: 14px; }
.neg-list li:last-child { border-bottom: none; }
.neg-rank { width: 22px; height: 22px; border-radius: 50%; background: #eef1f6; color: #6b7a90; font-size: 12px; display: inline-flex; align-items: center; justify-content: center; flex: none; }
.neg-rank.r1 { background: #fdece4; color: #b4552d; }
.neg-rank.r2 { background: #eef1f6; color: #5a6678; }
.neg-rank.r3 { background: #fff1d6; color: #b26a00; }
.neg-q { flex: 1; min-width: 0; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.neg-badge { font-size: 12px; color: #b26a00; background: #fff4e5; padding: 2px 8px; border-radius: 999px; flex: none; }
.neg-count { width: 40px; text-align: right; color: #d93026; font-weight: 600; flex: none; }
.notes { margin-top: 16px; }
.notes ul { margin: 0; padding-left: 18px; }
.notes li { font-size: 12px; color: #6b7a90; line-height: 1.9; }
@media (max-width: 900px) { .cards { grid-template-columns: repeat(2, 1fr); } .panels { grid-template-columns: 1fr; } }
</style>
