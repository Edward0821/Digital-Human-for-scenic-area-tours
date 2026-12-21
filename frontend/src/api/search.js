/**
 * 全文搜索接口封装（第十三周任务 B1，接口清单 v1.7 第三节 SEARCH-1 / SEARCH-2）。
 *
 * 契约（前后端唯一锚点，字段改动必须群里说 + 更新清单）：
 * - SEARCH-1 GET /api/v1/search?q=&page=&size=
 *     data: { total: number, list: [{ id, name, city, tickets, description, highlight }] }
 * - SEARCH-2 GET /api/v1/search/suggest?q=
 *     data: { list: string[] }   // 前 10 个候选名称
 *
 * 后端实现后的真实字段（SearchService.search）比契约少 city/tickets、
 * 多 intro / highlight_name / score。页面按"有则渲染、无则跳过"处理，两边都能跑；
 * 差异已列进交付说明，等群里确认后统一（不许悄悄改契约）。
 *
 * USE_MOCK：`VITE_SEARCH_MOCK=true npm run dev` 切本地假数据（后端三件套没起时演示页面用）。
 */
import { http } from './http'
import { mockSearch, mockSuggest } from './search.mock'

/** 是否走本地 mock（构建期注入，默认真接口） */
export const USE_MOCK = import.meta.env.VITE_SEARCH_MOCK === 'true'

/**
 * SEARCH-1 全文搜索
 * @param {{ q: string, page?: number, size?: number }} params
 * @returns {Promise<{ total: number, list: Array<object> }>}
 */
export async function fetchSearch({ q, page = 1, size = 10 }) {
  if (USE_MOCK) return mockSearch(q, page, size)
  const { data: res } = await http.get('/search', { params: { q, page, size } })
  return res.data || { total: 0, list: [] }
}

/**
 * SEARCH-2 下拉联想
 * @param {string} q
 * @returns {Promise<string[]>} 候选景点名（前 10）
 */
export async function fetchSuggest(q) {
  if (USE_MOCK) return mockSuggest(q).list
  const { data: res } = await http.get('/search/suggest', { params: { q } })
  return res.data?.list || []
}

/** 全量同步（ADMIN 兜底口，POST /admin/search/sync；前端仅留封装，页面暂不挂按钮） */
export async function syncSearchIndex() {
  const { data: res } = await http.post('/admin/search/sync')
  return res.data
}