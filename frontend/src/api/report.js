/**
 * 满意度报告页接口（第十五周追加 B RPT-5/6/7）。
 * 字段与后端 DashboardController 追加方法出参一一对应（契约见
 * docs/追加B-满意度报告页-交付说明-第7组.md）：
 *   summary  → { total, good, bad, goodRate, scope }         （RPT-5 全量口径）
 *   trend    → { days, list:[{date, good, bad, total}] }     （RPT-6 按日聚合，缺日补 0）
 *   negative → { list:[{question, badCount, lastAt}] }       （RPT-7 差评问题 TopN）
 *
 * 复用既有聚合，不为报告页新造口径：
 * - RPT-4 /admin/dashboard/trends 的 satisfaction{good,bad} 是 RPT-5 暂不可用时的降级口径
 *   （近 7 天），降级结果以 scope='WEEK' 标记，页面明确标注数据范围，不冒充全量；
 * - QA-4 /qa/hot-questions（复用 api/dashboard.getHotQuestions）作差评 × 热门交叉分析。
 *
 * USE_MOCK 开关：联调期可置 true 用固定数据画页面，后端通了置 false 切真（验收要求 false）。
 */
import { http } from './http'
import { getTrends } from './dashboard'

const USE_MOCK = false

const MOCK_SUMMARY = { total: 26, good: 21, bad: 5, goodRate: 81 }
const MOCK_TREND = {
  days: 14,
  list: [
    { date: '2026-12-05', good: 2, bad: 1, total: 3 },
    { date: '2026-12-06', good: 3, bad: 0, total: 3 },
    { date: '2026-12-07', good: 1, bad: 2, total: 3 },
    { date: '2026-12-08', good: 0, bad: 0, total: 0 },
    { date: '2026-12-09', good: 4, bad: 1, total: 5 },
    { date: '2026-12-10', good: 2, bad: 0, total: 2 },
    { date: '2026-12-11', good: 3, bad: 1, total: 4 },
    { date: '2026-12-12', good: 5, bad: 0, total: 5 },
    { date: '2026-12-13', good: 4, bad: 2, total: 6 },
    { date: '2026-12-14', good: 6, bad: 1, total: 7 },
    { date: '2026-12-15', good: 5, bad: 2, total: 7 },
    { date: '2026-12-16', good: 7, bad: 1, total: 8 },
    { date: '2026-12-17', good: 6, bad: 3, total: 9 },
    { date: '2026-12-18', good: 8, bad: 1, total: 9 },
  ],
}
const MOCK_NEGATIVE = {
  list: [
    { question: '凌云寺创建于什么时期？距今多久？', badCount: 3, lastAt: '2026-12-17 16:20:41' },
    { question: '乐山大佛的游船票价是多少？', badCount: 2, lastAt: '2026-12-18 09:12:07' },
  ],
}

/**
 * RPT-5 满意度总览（全量口径：total = 已评价数 GOOD+BAD）。
 * RPT-5 暂不可用/失败时自动降级 RPT-4 的近 7 天口径（scope='WEEK' 交给页面标注）；
 * RPT-4 也失败（后端整体不可达）则保持 reject，由页面顶部 banner 兜底。
 */
export async function getSatisfactionSummary() {
  if (USE_MOCK) return { ...MOCK_SUMMARY, scope: 'ALL' }
  try {
    const { data: res } = await http.get('/admin/dashboard/satisfaction-summary')
    return { ...res.data, scope: 'ALL' }
  } catch {
    // RPT-5 未上线/失败：降级 RPT-4 近 7 天口径（scope='WEEK' 由页面标注，不冒充全量）
    const trends = await getTrends()
    const { good = 0, bad = 0 } = trends.satisfaction || {}
    const total = good + bad
    return {
      total,
      good,
      bad,
      goodRate: total ? Math.round((good / total) * 100) : 0,
      scope: 'WEEK',
    }
  }
}

/** RPT-6 满意度按日趋势：近 days 天（缺省 14，后端上限 30），缺日补 0 */
export async function getSatisfactionTrend(days = 14) {
  if (USE_MOCK) return MOCK_TREND
  const { data: res } = await http.get('/admin/dashboard/satisfaction-trend', { params: { days } })
  return res.data
}

/** RPT-7 差评问题 TopN：按问题文本聚合 BAD 评价（limit 缺省 5，后端上限 20） */
export async function getNegativeQuestions(limit = 5) {
  if (USE_MOCK) return MOCK_NEGATIVE
  const { data: res } = await http.get('/admin/dashboard/negative-questions', { params: { limit } })
  return res.data
}
