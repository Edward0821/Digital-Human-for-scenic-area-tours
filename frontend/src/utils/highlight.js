/**
 * 高亮渲染工具（第十三周任务 B1-4：v-html 的 XSS 口径落地）。
 *
 * 背景：后端 ES highlight 用 pre_tags=<em> / post_tags=</em> 把命中词包起来返回，
 * 前端要出"百度那种红色高亮"，只能 v-html。但直接 v-html 等于把后端字符串当代码执行——
 * 一旦 ES 里某条数据被人塞了 <img onerror=...>，游客页就中招。
 *
 * 本函数的做法（答辩口径）：
 * 1) 先把整串**全部转义**（< > & " ' 都变成实体），此时任何标签都只是普通文本；
 * 2) 再把**仅有的 &lt;em&gt; / &lt;/em&gt;** 还原成真标签。
 * 结果：只放行 <em>，其余一律当文本显示，XSS 面收敛到"能不能伪造 em"这一无害程度
 * （em 只影响颜色，不能执行脚本、不能发请求）。
 */

const ESCAPE_MAP = {
  '&': '&amp;',
  '<': '&lt;',
  '>': '&gt;',
  '"': '&quot;',
  "'": '&#39;',
}

/** 转义为纯文本 HTML 实体 */
export function escapeHtml(text) {
  return String(text ?? '').replace(/[&<>"']/g, (ch) => ESCAPE_MAP[ch])
}

/** 只放行 <em></em> 的安全高亮：先全转义，再把 em 实体还原成标签 */
export function safeHighlight(rawHtml) {
  return escapeHtml(rawHtml).replace(/&lt;(\/?)em&gt;/g, '<$1em>')
}