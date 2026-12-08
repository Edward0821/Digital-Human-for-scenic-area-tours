<script setup>
/**
 * 数据大屏（第十三周追加三 RPT-3/4）：真数据版。
 *
 * 组件化口径：整页只组合既有能力——api/http（axios 封装）+ api/dashboard（RPT-3/4），
 * 图表用原生 CSS 柱状/div 圆环（不新造 echarts 依赖）；新页面只组合不新造。
 *
 * 刷新节奏：60s 拉一次（决策 16：大屏看趋势不看瞬时，秒级无决策价值还徒增 DB 压力）。
 * 每次提问后今日 PV +1（后端 QA-1 INCR），下一轮刷新就能看到变化。
 */
import { onMounted, onUnmounted, ref } from 'vue'
import { getRealtime, getTrends } from '../api/dashboard'

const realtime = ref({ pv: 0, totalQa: 0, avgLatency: 0 })
const trends = ref({ daily: [], satisfaction: { good: 0, bad: 0 } })
const loading = ref(true)
const error = ref('')
const lastUpdate = ref('')
let timer = null

async function load() {
  try {
    const [rt, tr] = await Promise.all([getRealtime(), getTrends()])
    realtime.value = rt || realtime.value
    trends.value = tr || trends.value
    error.value = ''
    lastUpdate.value = new Date().toLocaleTimeString('zh-CN', { hour12: false })
  } catch (e) {
    error.value = '数据加载失败，稍后自动重试'
  } finally {
    loading.value = false
  }
}

function maxCount() {
  return Math.max(1, ...(trends.value.daily || []).map((d) => d.count || 0))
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
  timer = setInterval(load, 60000) // 60s 自动刷新
})
onUnmounted(() => timer && clearInterval(timer))
</script>

<template>
  <div class="dashboard">
    <div class="dash-head">
      <h2>景区导览数据大屏</h2>
      <span class="dash-meta">{{ lastUpdate ? `最近更新 ${lastUpdate}` : '加载中…' }} · 每 60 秒自动刷新</span>
    </div>

    <div v-if="error" class="dash-error">{{ error }}</div>

    <div class="cards">
      <div class="card">
        <div class="card-label">今日 PV</div>
        <div class="card-value">{{ realtime.pv }}</div>
        <div class="card-hint">提问次数（Redis INCR）</div>
      </div>
      <div class="card">
        <div class="card-label">累计问答数</div>
        <div class="card-value">{{ realtime.totalQa }}</div>
        <div class="card-hint">qa_record 总数</div>
      </div>
      <div class="card">
        <div class="card-label">平均延迟</div>
        <div class="card-value">{{ realtime.avgLatency }}<small> ms</small></div>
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
        <div v-if="loading" class="panel-empty">加载中…</div>
        <div v-else-if="!trends.daily.length" class="panel-empty">暂无数据</div>
        <div v-else class="bars">
          <div v-for="d in trends.daily" :key="d.date" class="bar-col">
            <div class="bar-track">
              <div class="bar-fill" :style="{ height: (d.count / maxCount() * 100) + '%' }"></div>
            </div>
            <span class="bar-num">{{ d.count }}</span>
            <span class="bar-date">{{ d.date.slice(5) }}</span>
          </div>
        </div>
      </section>

      <section class="panel">
        <h3>满意度分布</h3>
        <div class="donut-wrap">
          <div class="donut" :style="{ background: hasRating() ? `conic-gradient(#2e7d32 0 ${goodPercent()}%, #c62828 ${goodPercent()}% 100%)` : '#e9edf2' }">
            <div class="donut-inner">{{ hasRating() ? goodPercent() + '%' : '暂无' }}</div>
          </div>
          <div class="legend">
            <div><span class="dot good"></span>好评 {{ trends.satisfaction.good }}</div>
            <div><span class="dot bad"></span>差评 {{ trends.satisfaction.bad }}</div>
          </div>
        </div>
      </section>
    </div>
  </div>
</template>

<style scoped>
.dashboard { max-width: 1100px; margin: 0 auto; }
.dash-head { display: flex; justify-content: space-between; align-items: baseline; margin-bottom: 20px; }
.dash-head h2 { font-size: 20px; margin: 0; }
.dash-meta { color: #6b7280; font-size: 13px; }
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
.bars { display: flex; align-items: flex-end; gap: 12px; height: 200px; }
.bar-col { flex: 1; display: flex; flex-direction: column; align-items: center; height: 100%; }
.bar-track { flex: 1; width: 100%; display: flex; align-items: flex-end; justify-content: center; }
.bar-fill { width: 60%; min-height: 2px; background: #1f3a5f; border-radius: 4px 4px 0 0; }
.bar-num { font-size: 12px; margin-top: 4px; }
.bar-date { font-size: 11px; color: #9ca3af; margin-top: 2px; }
.donut-wrap { display: flex; align-items: center; gap: 20px; }
.donut { width: 130px; height: 130px; border-radius: 50%; display: flex; align-items: center; justify-content: center; }
.donut-inner { width: 88px; height: 88px; border-radius: 50%; background: #fff; display: flex; align-items: center; justify-content: center; font-size: 22px; font-weight: 500; }
.legend div { margin: 8px 0; font-size: 13px; }
.dot { display: inline-block; width: 10px; height: 10px; border-radius: 50%; margin-right: 6px; }
.dot.good { background: #2e7d32; }
.dot.bad { background: #c62828; }
@media (max-width: 900px) { .cards { grid-template-columns: repeat(2, 1fr); } .panels { grid-template-columns: 1fr; } }
</style>
