/**
 * 大屏数据接口（第十三周追加三 RPT-3/4）。
 * 字段与后端 DashboardController 出参一一对应：
 *   realtime → { pv, totalQa, avgLatency }
 *   trends   → { daily:[{date,count}], satisfaction:{good,bad} }
 *
 * USE_MOCK 开关：联调期可置 true 用固定数据画页面，后端通了置 false 切真（验收要求 false）。
 */
import { http } from './http'

const USE_MOCK = false

const MOCK_REALTIME = { pv: 128, totalQa: 156, avgLatency: 238.6 }
const MOCK_TRENDS = {
  daily: [
    { date: '2026-12-01', count: 12 }, { date: '2026-12-02', count: 18 },
    { date: '2026-12-03', count: 9 },  { date: '2026-12-04', count: 24 },
    { date: '2026-12-05', count: 31 }, { date: '2026-12-06', count: 16 },
    { date: '2026-12-07', count: 21 },
  ],
  satisfaction: { good: 84, bad: 16 },
}

/** RPT-3 实时数据 */
export async function getRealtime() {
  if (USE_MOCK) return MOCK_REALTIME
  const { data: res } = await http.get('/admin/dashboard/realtime')
  return res.data
}

/** RPT-4 趋势数据（近 7 天 + 满意度） */
export async function getTrends() {
  if (USE_MOCK) return MOCK_TRENDS
  const { data: res } = await http.get('/admin/dashboard/trends')
  return res.data
}

/**
 * QA-4 本周热门问题榜（大屏底部"热门问答"块）
 * 后端：GET /api/v1/qa/hot-questions?limit=10 → data:{ week, list:[{rank,question,count}] }
 * 公开接口，游客端 FAQ 也复用同一份数据。
 */
export async function getHotQuestions(limit = 10) {
  const { data: res } = await http.get('/qa/hot-questions', { params: { limit } })
  return res.data
}
