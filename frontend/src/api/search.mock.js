/**
 * SEARCH-1/2 的本地 mock 数据源（第十三周任务 B1：按契约 mock 先行，不等后端）。
 *
 * 为什么还要留 mock：后端没起（ES/MySQL/Kafka 三件套没开）时也能演示页面三件；
 * `VITE_SEARCH_MOCK=true npm run dev` 即切到本文件。字段严格按接口清单 v1.7 第三节：
 * { id, name, city, tickets, description } + 前端补的 highlight / highlight_name / score。
 *
 * 注意：真实后端（SearchService）当前返回的是 { id, name, intro, highlight_name, highlight, score }，
 * 没有 city / tickets —— 页面按"字段存在才渲染"处理，两边都能跑（契约差异已在群里待确认）。
 */

const SPOTS = [
  { id: '10001', name: '黄果树瀑布', city: '安顺', tickets: 160, intro: '亚洲第一大瀑布，宽 101 米、高 77.8 米，水流自断崖跌落，声如雷鸣。' },
  { id: '10002', name: '庐山瀑布', city: '九江', tickets: 160, intro: '“飞流直下三千尺，疑是银河落九天”，李白笔下的三叠泉瀑布。' },
  { id: '10003', name: '镜泊湖瀑布', city: '牡丹江', tickets: 100, intro: '中国最大的火山熔岩堰塞湖瀑布，吊水楼瀑布宽 40 余米。' },
  { id: '10004', name: '德天瀑布', city: '崇左', tickets: 115, intro: '亚洲第一、世界第四大跨国瀑布，与越南板约瀑布相连。' },
  { id: '10005', name: '壶口瀑布', city: '临汾', tickets: 100, intro: '黄河上唯一的黄色大瀑布，“千里黄河一壶收”。' },
  { id: '10006', name: '诺日朗瀑布', city: '阿坝', tickets: 190, intro: '九寨沟内最宽的钙化瀑布，宽 270 米，藏语意为“雄伟壮观”。' },
  { id: '10007', name: '故宫博物院', city: '北京', tickets: 60, intro: '明清两代皇宫，现存世界最大、最完整的木结构宫殿建筑群。' },
  { id: '10008', name: '八达岭长城', city: '北京', tickets: 40, intro: '明长城中保存最好、最具代表性的一段，居庸关的前哨。' },
  { id: '10009', name: '西湖', city: '杭州', tickets: 0, intro: '“欲把西湖比西子，淡妆浓抹总相宜”，三面云山一面城。' },
  { id: '10010', name: '黄山风景区', city: '黄山', tickets: 230, intro: '奇松、怪石、云海、温泉四绝，世界文化与自然双遗产。' },
  { id: '10011', name: '张家界国家森林公园', city: '张家界', tickets: 228, intro: '三千奇峰拔地而起，电影《阿凡达》悬浮山的原型地。' },
  { id: '10012', name: '秦始皇兵马俑', city: '西安', tickets: 120, intro: '“世界第八大奇迹”，三个俑坑出土陶俑陶马近八千件。' },
  { id: '10013', name: '布达拉宫', city: '拉萨', tickets: 200, intro: '依红山而建的宫堡式建筑群，藏传佛教圣地。' },
  { id: '10014', name: '莫高窟', city: '敦煌', tickets: 238, intro: '现存规模最大、内容最丰富的佛教艺术宝库，735 个洞窟。' },
  { id: '10015', name: '乐山大佛', city: '乐山', tickets: 80, intro: '依岷江崖壁凿成的弥勒坐佛，通高 71 米，“山是一尊佛”。' },
  { id: '10016', name: '都江堰', city: '成都', tickets: 80, intro: '两千多年仍在灌溉成都平原的无坝引水工程。' },
  { id: '10017', name: '峨眉山', city: '乐山', tickets: 165, intro: '“峨眉天下秀”，金顶日出、云海、佛光是三大奇观。' },
  { id: '10018', name: '泰山', city: '泰安', tickets: 115, intro: '五岳之首，历代帝王封禅之地，十八盘直上南天门。' },
  { id: '10019', name: '华山', city: '渭南', tickets: 160, intro: '“奇险天下第一山”，长空栈道与鹞子翻身闻名。' },
  { id: '10020', name: '桂林漓江', city: '桂林', tickets: 210, intro: '喀斯特峰林夹岸，“桂林山水甲天下”的精华段。' },
  { id: '10021', name: '洱海', city: '大理', tickets: 0, intro: '苍山十九峰下的高原湖泊，环湖廊道串起双廊与喜洲。' },
  { id: '10022', name: '稻城亚丁', city: '甘孜', tickets: 146, intro: '仙乃日、央迈勇、夏诺多吉三座神山环绕的高山草甸。' },
  { id: '10023', name: '平遥古城', city: '晋中', tickets: 125, intro: '保存最完整的明清县城，晋商票号的发源地。' },
  { id: '10024', name: '亚龙湾', city: '三亚', tickets: 0, intro: '“天下第一湾”，七公里月牙形银白沙滩。' },
]

/** 把命中词包 <em>（模拟 ES highlight：pre_tags=<em> post_tags=</em>） */
function wrapEm(text, q) {
  if (!text || !q) return text || ''
  const idx = text.toLowerCase().indexOf(q.toLowerCase())
  if (idx < 0) return text
  return `${text.slice(0, idx)}<em>${text.slice(idx, idx + q.length)}</em>${text.slice(idx + q.length)}`
}

/** 相关度：名字命中 > 简介命中；命中位置越靠前分越高（模拟 BM25 排序观感） */
function scoreOf(spot, q) {
  let score = 0
  const nameIdx = spot.name.indexOf(q)
  const introIdx = spot.intro.indexOf(q)
  if (nameIdx >= 0) score += 10 - nameIdx
  if (introIdx >= 0) score += 3
  return score
}

/** SEARCH-1 mock：匹配 → 相关度排序 → 分页 → 补 highlight 字段 */
export function mockSearch(q, page = 1, size = 10) {
  const kw = q.trim()
  const hits = SPOTS.map((s) => ({ spot: s, score: scoreOf(s, kw) }))
    .filter((it) => it.score > 0)
    .sort((a, b) => b.score - a.score)
  const start = (page - 1) * size
  const list = hits.slice(start, start + size).map(({ spot, score }) => ({
    id: spot.id,
    name: spot.name,
    city: spot.city,
    tickets: spot.tickets,
    description: spot.intro,
    intro: spot.intro,
    highlight_name: wrapEm(spot.name, kw),
    highlight: wrapEm(spot.intro, kw),
    score: Number(score.toFixed(2)),
  }))
  return { total: hits.length, list }
}

/** SEARCH-2 mock：名字包含即候选，前 10 条 */
export function mockSuggest(q) {
  const kw = q.trim()
  if (!kw) return { list: [] }
  const list = SPOTS.filter((s) => s.name.includes(kw))
    .slice(0, 10)
    .map((s) => s.name)
  return { list }
}