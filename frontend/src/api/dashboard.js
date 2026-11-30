/**
 * 数据大屏接口预留（第十二周任务二 · 前端位 D，分支 feat/dashboard-ui）
 *
 * 契约依据：模块 8 RPT-3 / RPT-4；统一响应为 Result 四件套 code/message/data/traceId。
 * 当前后端大屏接口尚未上线，DashboardView 先用本地 mock 驱动；接口就绪后
 * 只需把视图内的 USE_MOCK 置为 false，数据源一行切换，页面结构不动。
 */
import { http } from './http'

/**
 * RPT-3 实时概览：今日 PV、累计问答数、平均延迟(ms)
 * 预留返回字段：{ pv, totalQa, avgLatency }（以后端契约 v1.5 实现态为准）
 */
export function fetchRealtime() {
    return http.get('/dashboard/realtime')
}

/**
 * RPT-4 近 7 天问答量趋势
 * 预留返回字段：data.list = [{ date: 'MM-DD', count: number }]
 */
export function fetchTrends() {
    return http.get('/dashboard/trends')
}

/**
 * QA-4 热门问题 TopN（大屏底部表格，后端 QA-4 上线后换真数据）
 * 预留返回字段：data.list = [{ rank, question, count }]
 * @param {number} limit 取前 N 条，大屏默认 Top10
 */
export function fetchHotQuestions(limit = 10) {
    return http.get('/qa/hot-questions', { params: { limit } })
}
