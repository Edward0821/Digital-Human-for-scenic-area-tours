/**
 * 景点封面：真实照片优先，渐变色卡兜底（视觉升级 12/27，12/31 接入实景图）
 * - 实景图来自 Wikimedia Commons 公版图（构建期 import.meta.glob 打进 dist，
 *   不依赖任何外链，评审机离线可用）；按名称关键词匹配
 * - 没有照片的景点（冷门点位）回退到 CSS 渐变 + 内联 SVG 山形剪影合成色卡，
 *   按 spotId 稳定取色（同一景点每次进页面同色，不闪烁）
 * - 六套景区色系：湖蓝/森绿/暮紫/赤陶/金沙/黛青
 * - 返回 style 对象直接绑 :style，供首页卡片与搜索结果卡片共用（单一来源）
 */

// Vite 构建期收集 assets/spots 下全部照片（key 为相对路径，value 为打包后 URL）
const IMAGES = import.meta.glob('../assets/spots/*.jpg', { eager: true, import: 'default' })

/** 景点名关键词 → 照片文件（顺序即优先级；文件缺失时自动跳过走兜底） */
const NAME_RULES = [
  ['大佛', 'dafu.jpg'],     // 乐山大佛（含"游船观佛"）
  ['凌云寺', 'lingyun.jpg'],
  ['乌尤寺', 'wuyou.jpg'],
  ['麻浩', 'mahao.jpg'],
  ['灵宝塔', 'lingbao.jpg'],
  ['东坡', 'dongpo.jpg'],
  ['沫若', 'moruo.jpg'],
  ['苏园', 'suyuan.jpg'],
]

const THEMES = [
  { name: 'lake', g1: '#3b82c4', g2: '#7cc4e8', g3: '#275e8f' }, // 湖蓝
  { name: 'forest', g1: '#2e9e6b', g2: '#7fd8ab', g3: '#1d6e4a' }, // 森绿
  { name: 'dusk', g1: '#7b6bc9', g2: '#b3a6ec', g3: '#4e3f96' }, // 暮紫
  { name: 'clay', g1: '#c96b4e', g2: '#eda585', g3: '#8f3f2a' }, // 赤陶
  { name: 'gold', g1: '#c99a3e', g2: '#ecd08a', g3: '#8f6a1f' }, // 金沙
  { name: 'ink', g1: '#4a6d8c', g2: '#8fb3cc', g3: '#2c455c' }, // 黛青
]

/** 稳定 hash（不引入依赖；字符串逐字符累乘散布，避免同前缀 id 同色） */
function hashId(id) {
  const s = String(id ?? '0')
  let h = 0
  for (let i = 0; i < s.length; i++) h = (h * 31 + s.charCodeAt(i)) % 997
  return h
}

/** 山形剪影 SVG（data URI，白色半透明叠加在渐变上，任意底色都协调） */
const MOUNTAIN_SVG =
  "data:image/svg+xml,%3Csvg xmlns='http://www.w3.org/2000/svg' viewBox='0 0 120 90' preserveAspectRatio='none'%3E%3Cpath d='M0 90 L28 34 L46 62 L66 20 L92 58 L120 30 L120 90 Z' fill='rgba(255,255,255,0.22)'/%3E%3Cpath d='M0 90 L22 58 L44 78 L70 44 L98 72 L120 52 L120 90 Z' fill='rgba(255,255,255,0.14)'/%3E%3Ccircle cx='96' cy='20' r='9' fill='rgba(255,255,255,0.30)'/%3E%3C/svg%3E"

/** 返回封面节点的 :style 绑定值：实景照片优先，无照片渐变色卡兜底 */
export function coverStyle(id, name) {
  const s = String(name || '')
  for (const [kw, file] of NAME_RULES) {
    const img = IMAGES[`../assets/spots/${file}`]
    if (kw && img && s.includes(kw)) {
      return {
        backgroundImage: `url("${img}")`,
        backgroundSize: 'cover',
        backgroundPosition: 'center',
      }
    }
  }
  const t = THEMES[hashId(id) % THEMES.length]
  return {
    backgroundImage: `url("${MOUNTAIN_SVG}"), linear-gradient(135deg, ${t.g2} 0%, ${t.g1} 55%, ${t.g3} 100%), radial-gradient(120% 120% at 20% 15%, rgba(255,255,255,0.28), transparent 45%)`,
    backgroundSize: 'cover, cover, cover',
    backgroundPosition: 'center, center, center',
  }
}
