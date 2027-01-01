<script setup>
/**
 * 数据大屏（第十三周追加三 RPT-3/4）：真数据版。
 *
 * 组件化口径：整页只组合既有能力——api/http（axios 封装）+ api/dashboard（RPT-3/4）
 * + utils/charts（ECharts 按需引入 + 防泄漏三件套）；新页面只组合不新造。
 * 核心图表用真 ECharts（星号必选框架）：柱状图/环图均为 echarts 实例渲染，
 * 60s 刷新走 setOption merge 原地更新——不重建实例、不重播动画、卸载统一 dispose。
 *
 * 刷新节奏：60s 拉一次（决策 16：大屏看趋势不看瞬时，秒级无决策价值还徒增 DB 压力）。
 * 每次提问后今日 PV +1（后端 QA-1 INCR），下一轮刷新就能看到变化。
 */
import { onMounted, onUnmounted, ref } from 'vue'
import { getRealtime, getTrends, getHotQuestions } from '../api/dashboard'
import { useChart, CHART_COLORS } from '../utils/charts'

const realtime = ref({ pv: 0, totalQa: 0, avgLatency: 0 })
const trends = ref({ daily: [], satisfaction: { good: 0, bad: 0 } })
const hotList = ref([])
const loading = ref(true)
const error = ref('')
const lastUpdate = ref('')
const REFRESH_SEC = 60
const countdown = ref(REFRESH_SEC)
let ticker = null

/** 两个图表容器与实例句柄（单例复用，见 utils/charts） */
const barsEl = ref(null)
const donutEl = ref(null)
const barsChart = useChart(barsEl)
const donutChart = useChart(donutEl)

/** 千分位：大屏动辄四位数，不加分隔符读起来费劲 */
const fmt = (n) => Number(n || 0).toLocaleString('zh-CN')

/** 近 7 天问答量柱状图 option：merge 更新只过渡变化数据，不重播入场动画 */
function renderBars() {
  const daily = trends.value.daily || []
  barsChart.render({
    grid: { left: 44, right: 12, top: 30, bottom: 30 },
    tooltip: { trigger: 'axis' },
    xAxis: {
      type: 'category',
      data: daily.map((d) => String(d.date || '').slice(5)),
      axisTick: { show: false },
    },
    yAxis: { type: 'value', minInterval: 1, splitLine: { lineStyle: { color: '#eef1f6' } } },
    series: [{
      name: '问答量',
      type: 'bar',
      data: daily.map((d) => d.count || 0),
      barWidth: '42%',
      itemStyle: { color: CHART_COLORS.primary, borderRadius: [4, 4, 0, 0] },
      label: { show: true, position: 'top', color: '#1f3a5f' },
    }],
  })
}

/** 满意度分布环图 option：环心好评率，空数据 title 显示"暂无"不画假数据 */
function renderDonut() {
  const { good = 0, bad = 0 } = trends.value.satisfaction || {}
  const rated = good + bad > 0
  donutChart.render({
    title: {
      text: rated ? `${goodPercent()}%` : '暂无',
      left: 'center',
      top: '36%',
      textStyle: { fontSize: 24, fontWeight: 500, color: '#1f3a5f' },
    },
    tooltip: { trigger: 'item', formatter: '{b}: {c}（{d}%）' },
    legend: { bottom: 0, icon: 'circle', itemWidth: 10, itemHeight: 10, textStyle: { fontSize: 12 } },
    series: [{
      type: 'pie',
      radius: ['58%', '82%'],
      center: ['50%', '46%'],
      label: { show: false },
      data: rated
        ? [
            { name: '好评', value: good, itemStyle: { color: CHART_COLORS.good } },
            { name: '差评', value: bad, itemStyle: { color: CHART_COLORS.bad } },
          ]
        : [],
    }],
  })
}

async function load() {
  loading.value = true
  // 三块分开发：热门问题接口挂了，主数据照常显示，只在顶部提示一行
  const [rtRes, trRes, hotRes] = await Promise.allSettled([
    getRealtime(),
    getTrends(),
    getHotQuestions(10),
  ])

  const fails = []
  if (rtRes.status === 'fulfilled' && rtRes.value) realtime.value = rtRes.value
  else if (rtRes.status === 'rejected') fails.push('实时数据')

  if (trRes.status === 'fulfilled' && trRes.value) {
    trends.value = trRes.value
    renderBars()
    renderDonut()
  } else if (trRes.status === 'rejected') {
    fails.push('趋势')
  }

  if (hotRes.status === 'fulfilled' && hotRes.value?.list) hotList.value = hotRes.value.list
  else if (hotRes.status === 'rejected') fails.push('热门问题')

  error.value = fails.length ? `${fails.join('、')}加载失败，其余区块正常，稍后自动重试` : ''
  if (!fails.length) lastUpdate.value = new Date().toLocaleTimeString('zh-CN', { hour12: false })
  countdown.value = REFRESH_SEC
  loading.value = false
}

function hasRating() {
  const { good = 0, bad = 0 } = trends.value.satisfaction || {}
  return good + bad > 0
}

function goodPercent() {
  const { good = 0, bad = 0 } = trends.value.satisfaction || {}
  const total = good + bad
  return total ? Math.round((good / total) * 100) : 0
}

onMounted(() => {
  load()
  // 只用一个 1s 计时器：既走倒计时，也负责到点刷新。
  // （此前是"60s 刷新 + 1s 倒计时"两个计时器，手动点刷新后倒计时归 60 但定时器起点没变，两者会越走越偏）
  ticker = setInterval(() => {
    if (loading.value) {
      // 请求还没回来：别继续倒计时，否则会连着触发第二次 load
      countdown.value = REFRESH_SEC
      return
    }
    countdown.value -= 1
    if (countdown.value <= 0) load()
  }, 1000)
})
onUnmounted(() => {
  if (ticker) clearInterval(ticker)
  ticker = null
})
</script>

<template>
  <div class="dashboard">
    <div class="dash-head">
      <h2 class="page-title">景区导览数据大屏</h2>
      <div class="dash-head-right">
        <span class="dash-meta">{{ lastUpdate ? `最近更新 ${lastUpdate}` : '加载中…' }} · 每 60 秒自动刷新</span>
        <span class="countdown" :class="{ busy: loading }">{{ loading ? '刷新中…' : `距下次刷新 ${countdown}s` }}</span>
        <button class="btn-refresh" :disabled="loading" @click="load">立即刷新</button>
        <!-- 追加B：满意度报告页入口（评价→定位→改进的管理视角） -->
        <router-link class="btn-refresh" to="/report">满意度报告 →</router-link>
      </div>
    </div>

    <div v-if="error" class="dash-error">{{ error }}</div>

    <div class="cards">
      <div class="card">
        <div class="card-label">今日 PV</div>
        <div class="card-value">{{ fmt(realtime.pv) }}</div>
        <div class="card-hint">提问次数（Redis INCR）</div>
      </div>
      <div class="card">
        <div class="card-label">累计问答数</div>
        <div class="card-value">{{ fmt(realtime.totalQa) }}</div>
        <div class="card-hint">qa_record 总数</div>
      </div>
      <div class="card">
        <div class="card-label">平均延迟</div>
        <div class="card-value">{{ Number(realtime.avgLatency || 0).toFixed(1) }}<small> ms</small></div>
        <div class="card-hint">端到端 AVG latency_ms</div>
      </div>
      <div class="card">
        <div class="card-label">好评率</div>
        <div class="card-value">{{ hasRating() ? goodPercent() + '%' : '暂无' }}</div>
        <div class="card-hint">GOOD / (GOOD+BAD)</div>
      </div>
    </div>

    <div class="panels">
      <section class="panel">
        <h3>近 7 天问答量</h3>
        <div class="chart-wrap">
          <div ref="barsEl" class="chart-box"></div>
          <div v-if="loading" class="panel-empty overlay">加载中…</div>
          <div v-else-if="!trends.daily.length" class="panel-empty overlay">暂无数据</div>
        </div>
      </section>

      <section class="panel">
        <h3>满意度分布</h3>
        <!-- 空数据：环图 title 显示"暂无"，不画 0% 假数据 -->
        <div ref="donutEl" class="chart-box donut-box"></div>
      </section>
    </div>

    <section class="panel hot-panel">
      <h3>本周热门问题 Top10</h3>
      <div v-if="loading && !hotList.length" class="panel-empty">加载中…</div>
      <div v-else-if="!hotList.length" class="panel-empty">本周暂无提问记录</div>
      <ol v-else class="hot-list">
        <li v-for="item in hotList" :key="item.rank">
          <span class="hot-rank" :class="'r' + item.rank">{{ item.rank }}</span>
          <span class="hot-q">{{ item.question }}</span>
          <span class="hot-bar"><i :style="{ width: (item.count / (hotList[0]?.count || 1)) * 100 + '%' }"></i></span>
          <span class="hot-count">{{ item.count }}</span>
        </li>
      </ol>
    </section>
  </div>
</template>

<style scoped>
.dashboard { max-width: 1100px; margin: 0 auto; }
.dash-head { display: flex; justify-content: space-between; align-items: baseline; margin-bottom: 20px; gap: 16px; flex-wrap: wrap; }
.dash-head h2 { font-size: 20px; margin: 0; }
.dash-head-right { display: flex; align-items: center; gap: 10px; }
.dash-meta { color: #6b7280; font-size: 13px; }
.countdown { font-size: 12px; color: #2f6fed; background: #eef3ff; padding: 3px 10px; border-radius: 999px; }
.countdown.busy { color: #b26a00; background: #fff4e5; }
.btn-refresh { border: 1px solid #d6dcea; background: #fff; color: #22384f; border-radius: 6px; padding: 5px 12px; font-size: 13px; cursor: pointer; }
.btn-refresh:hover:not(:disabled) { border-color: #2f6fed; color: #2f6fed; }
.btn-refresh:disabled { opacity: .6; cursor: not-allowed; }
.hot-panel { margin-top: 16px; }
.hot-list { list-style: none; margin: 0; padding: 0; }
.hot-list li { display: flex; align-items: center; gap: 12px; padding: 8px 0; border-bottom: 1px solid #f1f3f7; font-size: 14px; }
.hot-list li:last-child { border-bottom: none; }
.hot-rank { width: 22px; height: 22px; border-radius: 50%; background: #eef1f6; color: #6b7280; font-size: 12px; display: inline-flex; align-items: center; justify-content: center; flex: none; }
.hot-rank.r1 { background: #fff1d6; color: #b26a00; }
.hot-rank.r2 { background: #eef1f6; color: #5a6678; }
.hot-rank.r3 { background: #fdece4; color: #b4552d; }
.hot-q { flex: 1; min-width: 0; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.hot-bar { width: 26%; height: 8px; background: #f0f3f8; border-radius: 999px; overflow: hidden; flex: none; }
.hot-bar i { display: block; height: 100%; background: linear-gradient(90deg, #2f6fed, #6a97f3); border-radius: 999px; }
.hot-count { width: 48px; text-align: right; color: #1f3a5f; font-weight: 600; flex: none; }
.dash-error { background: #fdecea; color: #b3261e; padding: 10px 14px; border-radius: 8px; margin-bottom: 16px; }
.cards { display: grid; grid-template-columns: repeat(4, 1fr); gap: 16px; margin-bottom: 20px; }
.card { background: #fff; border: 1px solid #e5e7eb; border-radius: 12px; padding: 18px; }
.card-label { font-size: 13px; color: #6b7280; }
.card-value { font-size: 30px; font-weight: 500; color: #1f3a5f; margin: 8px 0; }
.card-value small { font-size: 14px; color: #6b7280; }
.card-hint { font-size: 12px; color: #9ca3af; }
.panels { display: grid; grid-template-columns: 2fr 1fr; gap: 16px; }
.panel { background: #fff; border: 1px solid #e5e7eb; border-radius: 12px; padding: 18px; }
.panel h3 { margin: 0 0 16px; font-size: 15px; font-weight: 500; }
.panel-empty { color: #9ca3af; font-size: 13px; padding: 40px 0; text-align: center; }
.chart-wrap { position: relative; height: 220px; }
.chart-box { width: 100%; height: 100%; }
.donut-box { height: 240px; }
.overlay { position: absolute; inset: 0; display: flex; align-items: center; justify-content: center; background: #fff; }
@media (max-width: 900px) { .cards { grid-template-columns: repeat(2, 1fr); } .panels { grid-template-columns: 1fr; } }
</style>
