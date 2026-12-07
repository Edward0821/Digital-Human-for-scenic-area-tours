<script setup>
/**
 * 数据大屏（第十二周任务二 · 前端位 D，分支 feat/dashboard-ui）
 *
 * 四区块布局：
 *  1. 顶部数字翻牌卡 ×3：今日 PV（RPT-3 realtime.counter）、累计问答数、平均延迟
 *  2. 左中折线图：近 7 天问答量趋势（RPT-4 trends）
 *  3. 右中饼图：满意度分布（好评 / 差评）
 *  4. 底部表格：热门问题 Top10（QA-4 上线后换真数据）
 *
 * 口径说明：
 *  - 先用本地 mock 驱动图表，接口字段按契约 RPT-3/4 预留好调用位置；后端接口上线后
 *    只需把 USE_MOCK 置为 false，数据源一行切换，页面结构不动。
 *  - 分钟级自动刷新（60s）：大屏面向决策看趋势，决策 16 不取秒级——秒级刷新既放大
 *    后端压力，决策视角也看不出秒级波动；卸载页面时必须清定时器、销毁图表实例，防泄漏。
 */
import { onMounted, onUnmounted, ref } from 'vue'
import * as echarts from 'echarts/core'
import { LineChart, PieChart } from 'echarts/charts'
import { GridComponent, TooltipComponent, LegendComponent } from 'echarts/components'
import { CanvasRenderer } from 'echarts/renderers'
import { fetchRealtime, fetchTrends, fetchHotQuestions } from '../api/dashboard'

echarts.use([LineChart, PieChart, GridComponent, TooltipComponent, LegendComponent, CanvasRenderer])

/** true=本地 mock 驱动；后端大屏接口上线后置 false 即切真数据 */
const USE_MOCK = true

/** 分钟级自动刷新间隔：60s */
const REFRESH_INTERVAL = 60 * 1000

// ---- mock 常量（接口就绪后整段删除即可） ----
const MOCK_REALTIME = { pvToday: 1286, totalQa: 4832, avgLatency: 342.5 }
const MOCK_SATISFACTION = { good: 356, bad: 48 }
const MOCK_HOT = [
  { rank: 1, question: '门票多少钱？', count: 128 },
  { rank: 2, question: '开放时间是什么时候？', count: 96 },
  { rank: 3, question: '怎么去景区？', count: 87 },
  { rank: 4, question: '有哪些必看景点？', count: 76 },
  { rank: 5, question: '学生票有优惠吗？', count: 65 },
  { rank: 6, question: '景区内有餐饮吗？', count: 58 },
  { rank: 7, question: '可以带宠物吗？', count: 49 },
  { rank: 8, question: '停车方便吗？', count: 44 },
  { rank: 9, question: '游览需要多长时间？', count: 38 },
  { rank: 10, question: '附近有住宿吗？', count: 31 },
]

/** 生成近 7 天日期标签（MM-DD），配套固定 mock 计数 */
function buildMockTrends() {
  const counts = [86, 102, 95, 121, 134, 118, 142]
  const list = []
  const today = new Date()
  for (let i = 6; i >= 0; i--) {
    const d = new Date(today)
    d.setDate(today.getDate() - i)
    const mm = String(d.getMonth() + 1).padStart(2, '0')
    const dd = String(d.getDate()).padStart(2, '0')
    list.push({ date: `${mm}-${dd}`, count: counts[6 - i] })
  }
  return list
}

// ---- 页面状态 ----
const realtime = ref({ ...MOCK_REALTIME })
const trends = ref(buildMockTrends())
const satisfaction = ref({ ...MOCK_SATISFACTION })
const hotList = ref([...MOCK_HOT])
const updatedAt = ref('')

const lineEl = ref(null)
const pieEl = ref(null)
let lineChart = null
let pieChart = null
let timer = null

/** 拉取大屏数据：mock 模式读本地常量；真实模式走预留接口位 */
async function loadData() {
  try {
    if (USE_MOCK) {
      trends.value = buildMockTrends()
      hotList.value = [...MOCK_HOT]
    } else {
      const [rtRes, trRes, hotRes] = await Promise.all([
        fetchRealtime(),
        fetchTrends(),
        fetchHotQuestions(10),
      ])
      const rt = rtRes.data?.data || {}
      realtime.value = {
        pvToday: rt.pv ?? rt.counter ?? 0,
        totalQa: rt.totalQa ?? rt.total ?? 0,
        avgLatency: rt.avgLatency ?? rt.avgLatencyMs ?? 0,
      }
      satisfaction.value = rt.satisfaction || { good: rt.good ?? 0, bad: rt.bad ?? 0 }
      trends.value = trRes.data?.data?.list || []
      hotList.value = hotRes.data?.data?.list || []
    }
    renderCharts()
    updatedAt.value = new Date().toLocaleTimeString('zh-CN', { hour12: false })
    console.info('[dashboard] 数据已刷新', updatedAt.value)
  } catch (e) {
    console.warn('[dashboard] 数据刷新失败', e?.message || e)
  }
}

function renderLine() {
  if (!lineChart) return
  lineChart.setOption({
    tooltip: { trigger: 'axis' },
    grid: { left: 44, right: 20, top: 30, bottom: 30 },
    xAxis: {
      type: 'category',
      boundaryGap: false,
      data: trends.value.map((t) => t.date),
    },
    yAxis: { type: 'value', minInterval: 1 },
    series: [
      {
        name: '问答量',
        type: 'line',
        smooth: true,
        areaStyle: {},
        itemStyle: { color: '#1f6feb' },
        data: trends.value.map((t) => t.count),
      },
    ],
  })
}

function renderPie() {
  if (!pieChart) return
  pieChart.setOption({
    tooltip: { trigger: 'item' },
    legend: { bottom: 0 },
    series: [
      {
        name: '满意度分布',
        type: 'pie',
        radius: ['40%', '68%'],
        label: { formatter: '{b}: {c}（{d}%）' },
        data: [
          { name: '好评', value: satisfaction.value.good, itemStyle: { color: '#37b876' } },
          { name: '差评', value: satisfaction.value.bad, itemStyle: { color: '#e5636b' } },
        ],
      },
    ],
  })
}

function renderCharts() {
  renderLine()
  renderPie()
}

function initCharts() {
  if (lineEl.value) lineChart = echarts.init(lineEl.value)
  if (pieEl.value) pieChart = echarts.init(pieEl.value)
}

function onResize() {
  lineChart?.resize()
  pieChart?.resize()
}

onMounted(() => {
  initCharts()
  loadData()
  timer = setInterval(loadData, REFRESH_INTERVAL)
  window.addEventListener('resize', onResize)
  console.info('[dashboard] 大屏已挂载，60s 自动刷新已启动')
})

onUnmounted(() => {
  // 防泄漏：清定时器 → 解绑 resize → 销毁图表实例
  if (timer) {
    clearInterval(timer)
    timer = null
  }
  window.removeEventListener('resize', onResize)
  lineChart?.dispose()
  pieChart?.dispose()
  lineChart = null
  pieChart = null
  console.info('[dashboard] 大屏已卸载，定时器与图表实例已清理')
})
</script>

<template>
  <section class="dashboard">
    <div class="dash-head">
      <h2>景区问答数据大屏</h2>
      <span class="updated-at">最近更新：{{ updatedAt || '--' }}</span>
    </div>

    <!-- 顶部数字卡 ×3：今日 PV / 累计问答数 / 平均延迟 -->
    <div class="stat-cards">
      <div class="stat-card">
        <div class="stat-label">今日 PV</div>
        <div class="stat-value">{{ realtime.pvToday }}</div>
      </div>
      <div class="stat-card">
        <div class="stat-label">累计问答数</div>
        <div class="stat-value">{{ realtime.totalQa }}</div>
      </div>
      <div class="stat-card">
        <div class="stat-label">平均延迟</div>
        <div class="stat-value">
          {{ realtime.avgLatency }}<span class="unit">ms</span>
        </div>
      </div>
    </div>

    <!-- 中部：近 7 天趋势折线 + 满意度饼图 -->
    <div class="chart-row">
      <div class="panel line-panel">
        <h3>近 7 天问答量趋势</h3>
        <div ref="lineEl" class="chart-box"></div>
      </div>
      <div class="panel pie-panel">
        <h3>满意度分布</h3>
        <div ref="pieEl" class="chart-box"></div>
      </div>
    </div>

    <!-- 底部：热门问题 Top10（QA-4 上线后换真数据） -->
    <div class="panel hot-panel">
      <h3>热门问题 Top10</h3>
      <table class="hot-table">
        <thead>
          <tr>
            <th class="col-rank">排名</th>
            <th>问题</th>
            <th class="col-count">次数</th>
          </tr>
        </thead>
        <tbody>
          <tr v-for="item in hotList" :key="item.rank">
            <td class="col-rank">{{ item.rank }}</td>
            <td>{{ item.question }}</td>
            <td class="col-count">{{ item.count }}</td>
          </tr>
          <tr v-if="!hotList.length">
            <td colspan="3" class="empty">暂无数据</td>
          </tr>
        </tbody>
      </table>
    </div>
  </section>
</template>

<style scoped>
.dashboard {
  display: flex;
  flex-direction: column;
  gap: 16px;
}

.dash-head {
  display: flex;
  align-items: baseline;
  justify-content: space-between;
}

.dash-head h2 {
  margin: 0;
  font-size: 20px;
  color: #1f3a5f;
}

.updated-at {
  font-size: 13px;
  color: #6b7a90;
}

.stat-cards {
  display: grid;
  grid-template-columns: repeat(3, 1fr);
  gap: 16px;
}

.stat-card {
  background: #fff;
  border-radius: 10px;
  padding: 20px 24px;
  box-shadow: 0 2px 8px rgba(31, 58, 95, 0.08);
}

.stat-label {
  font-size: 13px;
  color: #6b7a90;
}

.stat-value {
  margin-top: 8px;
  font-size: 30px;
  font-weight: 700;
  color: #1f3a5f;
}

.stat-value .unit {
  margin-left: 4px;
  font-size: 13px;
  font-weight: 400;
  color: #6b7a90;
}

.chart-row {
  display: grid;
  grid-template-columns: 2fr 1fr;
  gap: 16px;
}

.panel {
  background: #fff;
  border-radius: 10px;
  padding: 16px 20px;
  box-shadow: 0 2px 8px rgba(31, 58, 95, 0.08);
}

.panel h3 {
  margin: 0 0 12px;
  font-size: 16px;
  color: #22384f;
}

.chart-box {
  height: 280px;
}

.hot-table {
  width: 100%;
  border-collapse: collapse;
  font-size: 14px;
}

.hot-table th,
.hot-table td {
  padding: 10px 12px;
  border-bottom: 1px solid #eef1f6;
  text-align: left;
}

.hot-table th {
  color: #6b7a90;
  font-weight: 600;
}

.col-rank {
  width: 70px;
}

.col-count {
  width: 100px;
  text-align: right;
}

.hot-table td.col-count {
  text-align: right;
}

.empty {
  text-align: center;
  color: #9aa7b8;
  padding: 24px 0;
}
</style>
