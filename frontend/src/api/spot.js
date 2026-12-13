/**
 * 景点接口封装（第十三周追加任务二，契约模块 4：SPOT-1 / SPOT-2）。
 *
 * 契约（前后端唯一锚点，字段改动必须群里说 + 更新清单）：
 * - SPOT-1 GET /api/v1/scenic-spots?name=&page=&size=&sort=
 *     data: { total, has_more, list: [{ spot_id, name, intro, history, culture,
 *                                      image_url, coordinates, created_at }] }
 * - SPOT-2 GET /api/v1/scenic-spots/{spot_id}
 *     data: 同上单对象；404 → code 20006
 * - spot_id 为字符串（防 2^53 精度丢失），前端一律当字符串用，勿 Number() 转换。
 *
 * 追加一协调点：HomeView 卡片 itemId 自本文件上线起切换为 spot_id（= scenic_spot.id），
 * 埋点/点赞的 itemId 与画像键同源；切换时机群里对齐（REC 画像旧代号数据自然过期）。
 */
import { http } from './http'

/**
 * SPOT-1 景点列表
 * @param {{ page?: number, size?: number, name?: string, sort?: string }} [params]
 * @returns {Promise<{ total: number, has_more: boolean, list: Array<object> }>}
 */
export async function fetchSpots({ page = 1, size = 8, name, sort } = {}) {
  const { data: res } = await http.get('/scenic-spots', {
    params: { page, size, name, sort },
  })
  return res.data || { total: 0, has_more: false, list: [] }
}

/**
 * SPOT-2 景点详情
 * @param {string} spotId 字符串 id（防 2^53）
 * @returns {Promise<object>} { spot_id, name, intro, history, culture, image_url, coordinates, created_at }
 */
export async function fetchSpotDetail(spotId) {
  const { data: res } = await http.get(`/scenic-spots/${spotId}`)
  return res.data
}
