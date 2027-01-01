<script setup>
/**
 * 景点搜索页（第十三周任务 B1）——老师点名的"搜索页三件"都在本文件：
 *   ① 防抖 500ms   ② 下拉联想 300ms   ③ em 关键字高亮
 * 另加分页（el-pagination）、排序（相关度 / 票价）、加载-空-失败三态。
 *
 * ── 防抖原理（答辩口径）──────────────────────────────────────────
 * 每次输入都 clearTimeout 掉上一个待执行的计时器，再 setTimeout 500ms 注册新的；
 * 只要用户还在敲，计时器永远活不到 500ms，就被下一次输入清掉——所以只有"停止输入满 500ms"
 * 那一次才会真的发 SEARCH-1。Network 面板能看到：连续敲 5 个字符 = 1 个 /search 请求。
 * 为什么需要：一个字符发一次请求会打爆后端（也让结果乱序闪烁），防抖把 N 次合并成 1 次。
 *
 * ── v-html 的 XSS 口径（答辩必问）────────────────────────────────
 * 高亮字符串来自后端 ES 的 highlight 字段（pre_tags=<em>），要出红色高亮只能用 v-html。
 * 我们不直接吃后端那串 HTML，而是先交给 utils/highlight.js 的 safeHighlight()：
 * 整串全转义 → 只还原 <em> / </em>。于是"只放行 em 标签"，其余 <script>/<img onerror>
 * 一律变成可见文本。em 只能改颜色，不能执行脚本，风险被收敛到无害。
 *
 * ── 三态（老师"反馈状态可见"考点）──────────────────────────────
 * loading → el-skeleton；失败 → el-result + 重试按钮；空结果 → el-empty；有结果 → 列表。
 * 另用请求序号 seq 丢弃过期响应：先搜"瀑布"再搜"故宫"，慢回来的"瀑布"结果不会覆盖"故宫"。
 */
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { fetchSearch, fetchSuggest, USE_MOCK } from '../api/search'
import { fetchSpots } from '../api/spot'
import { safeHighlight } from '../utils/highlight'
import { trackClick } from '../utils/track'
import { coverStyle } from '../utils/cover'
import SpotDetailDialog from '../components/SpotDetailDialog.vue'

const SEARCH_DEBOUNCE = 500 // SEARCH-1：停止输入 500ms 才发请求
const SUGGEST_DEBOUNCE = 300 // SEARCH-2：联想更即时，每敲一个字符防抖 300ms
const PAGE_SIZE = 10
// 热门推荐兜底词：与景点库真实数据匹配（乐山大佛景区）；页面加载后由 SPOT-1 接口动态覆盖
const HOT_WORDS = ['乐山大佛', '凌云寺', '乌尤寺', '麻浩崖墓', '灵宝塔', '大佛']
const hotWords = ref([...HOT_WORDS])

// ── 最近搜索（本机真实搜索历史，localStorage 驱动）──────────────
// 真实实现：搜索成功后把关键词写入 localStorage（去重、最新在前、上限 8 个），
// 本机游客真实搜索行为驱动——命中接口失败不记录（避免记录搜不到的错词）。
const RECENT_KEY = 'scenic:recent-searches'
const RECENT_MAX = 8

function loadRecent() {
  try {
    const raw = JSON.parse(localStorage.getItem(RECENT_KEY) || '[]')
    return Array.isArray(raw) ? raw.filter((w) => typeof w === 'string' && w.trim()) : []
  } catch {
    return []
  }
}

const recentWords = ref(loadRecent())

function saveRecent(word) {
  const next = [word, ...recentWords.value.filter((w) => w !== word)].slice(0, RECENT_MAX)
  recentWords.value = next
  try {
    localStorage.setItem(RECENT_KEY, JSON.stringify(next))
  } catch {
    // localStorage 不可用（隐私模式等）：最近搜索静默失效，不影响搜索主链路
  }
}

function clearRecent() {
  recentWords.value = []
  try {
    localStorage.removeItem(RECENT_KEY)
  } catch {
    // 同上，静默失效
  }
}

const keyword = ref('')
const rows = ref([])
const hotSpots = ref([]) // 未搜索态的"探索景点"卡片（SPOT-1 全量数据，名称+简介+封面）
const total = ref(0)
const page = ref(1)
const size = ref(PAGE_SIZE)
const loading = ref(false)
const errorMsg = ref('')
const searched = ref(false) // 是否已经搜过一次（决定显示引导语还是空态）
const sortBy = ref('relevance')

let timer = null // 防抖计时器（SEARCH-1）
let seq = 0 // 请求序号：只认最后一次请求的响应

/** 当前返回里有没有票价字段（真实后端暂未返回 tickets，票价排序自动置灰而不是骗人） */
const hasPrice = computed(() => rows.value.some((r) => r.tickets !== null && r.tickets !== undefined))

/** 排序：相关度=后端 BM25 顺序（不动）；票价=当前页内本地排序 */
const sortedRows = computed(() => {
  const list = rows.value.slice()
  if (sortBy.value === 'priceAsc') return list.sort((a, b) => (a.tickets ?? 0) - (b.tickets ?? 0))
  if (sortBy.value === 'priceDesc') return list.sort((a, b) => (b.tickets ?? 0) - (a.tickets ?? 0))
  return list
})

function resetState() {
  seq++ // 关键：清空也是一次"新状态"，让此前在途的请求全部作废，避免清空后旧结果又冒出来
  rows.value = []
  total.value = 0
  page.value = 1
  searched.value = false
  errorMsg.value = ''
  loading.value = false
}

/** 真正发 SEARCH-1（翻页、点搜索按钮、选联想词、回车都走它，不再防抖） */
async function doSearch(targetPage = 1) {
  clearTimeout(timer)
  const q = keyword.value.trim()
  if (!q) {
    resetState()
    return
  }
  const mySeq = ++seq
  loading.value = true
  errorMsg.value = ''
  try {
    const data = await fetchSearch({ q, page: targetPage, size: size.value })
    if (mySeq !== seq) return // 过期响应：丢弃，防止旧结果覆盖新结果
    rows.value = Array.isArray(data.list) ? data.list : []
    total.value = Number(data.total ?? 0)
    page.value = targetPage
    searched.value = true
    saveRecent(q) // 搜索成功才记入最近搜索（真实行为数据）
  } catch (e) {
    if (mySeq !== seq) return
    rows.value = []
    total.value = 0
    searched.value = true
    errorMsg.value = e?.response?.data?.message || e?.message || '搜索请求失败，请稍后重试'
  } finally {
    if (mySeq === seq) loading.value = false
  }
}

/** 输入即重置计时器：停止 500ms 才触发（防抖核心两行） */
function scheduleSearch() {
  clearTimeout(timer)
  if (!keyword.value.trim()) {
    resetState()
    return
  }
  timer = setTimeout(() => doSearch(1), SEARCH_DEBOUNCE)
}

// 用 watch 盯住输入值来驱动防抖：不管来自键盘、粘贴、清除还是程序赋值都会触发，
// 比只听 el-autocomplete 的 @input 稳（后者在部分输入路径下不派发）。
// 点联想词/热门词时已经同步搜过，用 skipWatch 跳过这次防抖，避免重复请求。
let skipWatch = false
watch(keyword, () => {
  if (skipWatch) {
    skipWatch = false
    return
  }
  scheduleSearch()
})

/** el-autocomplete 的联想数据源：组件自带 300ms 防抖（SUGGEST_DEBOUNCE）调 SEARCH-2 */
async function fetchSuggestions(queryString, cb) {
  const q = String(queryString || '').trim()
  if (!q) {
    cb([])
    return
  }
  try {
    const names = await fetchSuggest(q)
    cb((names || []).map((name) => ({ value: name })))
  } catch {
    cb([]) // 联想失败静默：不能因为联想挂了就打断用户输入
  }
}

/** 点选联想词 = 立即搜索（不再等 500ms） */
function onSelect(item) {
  skipWatch = true
  keyword.value = item.value
  doSearch(1)
}

function pickHot(word) {
  skipWatch = true
  keyword.value = word
  doSearch(1)
}

/** 点最近搜索词 = 立即搜索（skipWatch 跳过防抖，同 pickHot 口径） */
function pickRecent(word) {
  pickHot(word)
}

function onPageChange(p) {
  doSearch(p)
}

// ---- 结果卡片 → 景点详情弹层（SPOT-2 公共组件，与首页同款交互） ----
const detailVisible = ref(false)
const detailId = ref('')
const detailName = ref('')

function openDetail(item) {
  trackClick(String(item.id)) // 点击埋点：itemId=spot_id，与首页口径一致
  detailId.value = item.id
  detailName.value = String(item.name || '').replace(/<\/?em>/g, '') // 纯名称（去高亮标签）
  detailVisible.value = true
}

function onSizeChange(s) {
  size.value = s
  doSearch(1)
}

function onClear() {
  resetState()
}

/** 热门推荐动态化：SPOT-1 取真实景点名做热搜词（接口失败保留兜底词，保证行不空） */
onMounted(async () => {
  try {
    const data = await fetchSpots({ page: 1, size: 6 })
    const list = data.list || []
    const names = list.map((s) => s.name).filter(Boolean)
    if (names.length) hotWords.value = names.slice(0, 6)
    hotSpots.value = list // 未搜索态"探索景点"直接铺热门景点，页面不空、游客免打字
  } catch {
    // 景点接口不可达：保留兜底词，不影响搜索主链路
  }
})

onBeforeUnmount(() => clearTimeout(timer)) // 离开页面清计时器，防止卸载后还发请求
</script>

<template>
  <div class="search-view">
    <header class="page-head">
      <h2 class="page-title">景点搜索</h2>
      <p class="sub">
        输入景点名称，实时联想补全，命中的关键字高亮显示。
        <span v-if="USE_MOCK" class="mock-flag">当前为本地 mock 数据</span>
      </p>
    </header>

    <div class="search-bar">
      <el-autocomplete
        v-model="keyword"
        class="search-input"
        :fetch-suggestions="fetchSuggestions"
        :debounce="SUGGEST_DEBOUNCE"
        :trigger-on-focus="false"
        placeholder="输入景点名称，如：乐山大佛 / 灵宝塔 / 苏园"
        maxlength="50"
        clearable
        size="large"
        @select="onSelect"
        @keyup.enter="doSearch(1)"
        @clear="onClear"
      />
      <el-button type="primary" size="large" @click="doSearch(1)">搜索</el-button>
    </div>

    <div v-if="!searched && !loading" class="hot-words">
      <span class="hot-label">热门推荐：</span>
      <el-link
        v-for="w in hotWords"
        :key="w"
        type="primary"
        underline="never"
        @click="pickHot(w)"
      >
        {{ w }}
      </el-link>
    </div>

    <!-- 最近搜索：本机真实搜索历史（localStorage，去重最新在前，上限 8 个） -->
    <div v-if="!searched && !loading && recentWords.length" class="hot-words">
      <span class="hot-label">最近搜索：</span>
      <el-link
        v-for="w in recentWords"
        :key="w"
        type="info"
        underline="never"
        @click="pickRecent(w)"
      >
        {{ w }}
      </el-link>
      <el-link type="danger" underline="never" class="recent-clear" @click="clearRecent">
        清空
      </el-link>
    </div>

    <div v-if="searched && !errorMsg" class="toolbar">
      <span class="total">共 <b>{{ total }}</b> 条结果</span>
      <el-select v-model="sortBy" size="small" class="sort-select">
        <el-option label="按相关度" value="relevance" />
        <el-option label="票价从低到高" value="priceAsc" :disabled="!hasPrice" />
        <el-option label="票价从高到低" value="priceDesc" :disabled="!hasPrice" />
      </el-select>
      <span v-if="!hasPrice" class="hint">票价信息暂未开放，暂时无法按票价排序</span>
    </div>

    <!-- 状态一：加载中 -->
    <div v-if="loading" class="state-card">
      <el-skeleton :rows="4" animated />
    </div>

    <!-- 状态二：请求失败（可重试） -->
    <el-result
      v-else-if="errorMsg"
      class="state-card"
      icon="error"
      title="搜索失败"
      :sub-title="errorMsg"
    >
      <template #extra>
        <el-button type="primary" @click="doSearch(page)">重试</el-button>
      </template>
    </el-result>

    <!-- 状态三：无结果 -->
    <el-empty
      v-else-if="searched && !rows.length"
      class="state-card"
      description="没有找到相关景点，换个关键词试试（如：大佛）"
    />

    <!-- 有结果：实景照片卡片（无照片的景点回退渐变色卡，见 utils/cover.js） -->
    <ul v-else-if="rows.length" class="result-list">
      <li v-for="item in sortedRows" :key="item.id" class="result-item" @click="openDetail(item)">
        <div class="cover" :style="coverStyle(item.id, item.name)" aria-hidden="true"></div>
        <div class="result-body">
          <!-- v-html 只吃 safeHighlight 的产物（只放行 <em>），见文件头 XSS 口径 -->
          <h3 class="result-title" v-html="safeHighlight(item.highlight_name || item.name)"></h3>
          <p class="result-meta">
            <span v-if="item.city" class="tag">{{ item.city }}</span>
            <span v-if="item.tickets !== null && item.tickets !== undefined" class="tag tag-price">
              票价 ¥{{ item.tickets }}
            </span>
          </p>
          <p
            class="result-desc"
            v-html="safeHighlight(item.highlight || item.intro || item.description || '')"
          ></p>
        </div>
      </li>
    </ul>

    <div v-if="searched && !errorMsg && total > 0" class="pager">
      <el-pagination
        background
        layout="total, sizes, prev, pager, next, jumper"
        :total="total"
        :page-size="size"
        :current-page="page"
        :page-sizes="[10, 20, 50]"
        @current-change="onPageChange"
        @size-change="onSizeChange"
      />
    </div>

    <!-- 未搜索态：探索景点——热门景点封面卡直接铺出来，点击开详情（页面不空、游客免打字） -->
    <section v-if="!searched && !loading && hotSpots.length" class="explore">
      <h3>探索景点</h3>
      <div class="explore-grid">
        <div
          v-for="s in hotSpots"
          :key="s.id"
          class="explore-card"
          @click="openDetail(s)"
        >
          <div class="explore-cover" :style="coverStyle(s.id, s.name)" aria-hidden="true"></div>
          <div class="explore-body">
            <div class="explore-name">{{ s.name }}</div>
            <div class="explore-desc">{{ s.intro || s.description || '点击查看详情' }}</div>
          </div>
        </div>
      </div>
    </section>

    <p v-if="rows.length" class="click-hint">点击结果卡片可查看景点详情，或直接问 AI 导览</p>

    <!-- 景点详情弹层：SPOT-2 公共组件（与首页同款，点击卡片打开） -->
    <SpotDetailDialog
      v-model="detailVisible"
      :item-id="detailId"
      :name="detailName"
    />
  </div>
</template>

<style scoped>
/* 组件化标准：字号只用 12/13/14/16/20 五档；语义色只用主色 #2f6fed + 危险 #d93026 + 中性灰 */
.search-view {
  max-width: 880px;
  margin: 0 auto;
}

.click-hint {
  text-align: center;
  font-size: 12px;
  color: var(--ink-2, #6b7a90);
  margin: 6px 0 20px;
}

/* 未搜索态"探索景点"：热门景点封面卡（与首页上图下文同款结构） */
.explore h3 { margin: 26px 0 14px; color: var(--ink, #1c2b45); }
.explore-grid {
  display: grid;
  grid-template-columns: repeat(auto-fill, minmax(250px, 1fr));
  gap: 16px;
  margin-bottom: 28px;
}
.explore-card {
  border: 1px solid var(--card-border, #e3e8f0);
  border-radius: var(--radius, 14px);
  overflow: hidden;
  cursor: pointer;
  background: var(--card-bg, #fff);
  box-shadow: var(--shadow-card, none);
  transition: transform 0.18s, box-shadow 0.18s;
}
.explore-card:hover { transform: translateY(-4px); box-shadow: var(--shadow-hover, none); }
.explore-cover { height: 92px; }
.explore-body { padding: 12px 14px 14px; }
.explore-name { font-weight: 700; margin-bottom: 6px; color: var(--ink, #1c2b45); }
.explore-desc {
  font-size: 12px;
  color: var(--ink-2, #6b7a90);
  line-height: 1.6;
  display: -webkit-box;
  -webkit-line-clamp: 2;
  -webkit-box-orient: vertical;
  overflow: hidden;
}

.page-head h2 {
  margin: 0 0 6px;
  font-size: 20px;
}

.page-head .sub {
  margin: 0 0 16px;
  font-size: 13px;
  color: #6b7a90;
  line-height: 1.6;
}

.mock-flag {
  color: #d93026;
}

.search-bar {
  display: flex;
  gap: 10px;
  margin-bottom: 12px;
}

.search-input {
  flex: 1;
}

.hot-words {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 10px;
  font-size: 13px;
  margin-bottom: 16px;
}

/* 热门/最近词 chip 化：圆角药丸 + hover 浮起，替换裸链接（与首页推荐 chip 同款） */
.hot-words :deep(.el-link),
.hot-words :deep(.el-link .el-link__inner) {
  font-size: 13px;
}

.hot-words :deep(.el-link) {
  padding: 5px 14px;
  border-radius: 999px;
  border: 1px solid var(--card-border, #e3e8f0);
  background: rgba(255, 255, 255, 0.85);
  transition: transform 0.15s, box-shadow 0.15s, background 0.15s;
}

.hot-words :deep(.el-link:hover) {
  transform: translateY(-1px);
  box-shadow: 0 3px 10px rgba(47, 111, 237, 0.14);
  background: #fff;
}

.hot-label {
  color: var(--ink-2, #6b7a90);
}

.recent-clear {
  margin-left: 4px;
  font-size: 12px;
}

.toolbar {
  display: flex;
  align-items: center;
  gap: 12px;
  font-size: 13px;
  color: #6b7a90;
  margin-bottom: 12px;
}

.toolbar .total b {
  color: #2f6fed;
  font-size: 14px;
}

.sort-select {
  width: 200px;
}

.hint {
  font-size: 12px;
  color: #8a94a6;
}

.state-card {
  background: #fff;
  border: 1px solid #e3e8f0;
  border-radius: 8px;
  padding: 20px 24px;
}

.result-list {
  list-style: none;
  margin: 0;
  padding: 0;
}

.result-item {
  display: flex;
  gap: 16px;
  background: var(--card-bg, #fff);
  border: 1px solid var(--card-border, #e3e8f0);
  border-radius: var(--radius, 14px);
  padding: 16px;
  margin-bottom: 14px;
  box-shadow: var(--shadow-card, none);
  transition: transform 0.18s, box-shadow 0.18s;
  cursor: pointer;
}

.result-item:hover {
  transform: translateY(-2px);
  box-shadow: var(--shadow-hover, none);
}

/* 渐变封面块（视觉升级 12/27）：cover.js 按景点 id 生成景区色系，替代纯文字列表的"素" */
.cover {
  flex: 0 0 108px;
  min-height: 108px;
  border-radius: 10px;
  align-self: stretch;
}

.result-body {
  flex: 1;
  min-width: 0;
}

.result-title {
  margin: 0 0 8px;
  font-size: 16px;
  font-weight: 600;
  color: #1f3a5f;
}

/* 高亮：只对 em 生效（em 由 safeHighlight 放行） */
.result-title :deep(em),
.result-desc :deep(em) {
  color: #d93026;
  font-style: normal;
  font-weight: 600;
}

.result-meta {
  margin: 0 0 8px;
  display: flex;
  align-items: center;
  gap: 10px;
  font-size: 12px;
  color: #6b7a90;
}

.tag {
  background: var(--brand-soft, #f0f4fb);
  color: var(--brand, #2f6fed);
  border: 1px solid rgba(47, 111, 237, 0.18);
  border-radius: 999px;
  padding: 1px 10px;
}

.tag-price {
  background: #fff7ec;
  color: #b3541e;
  border-color: rgba(179, 84, 30, 0.22);
}

.score {
  color: #8a94a6;
}

.pid {
  color: #8a94a6;
}

.result-desc {
  margin: 0;
  font-size: 13px;
  line-height: 1.7;
  color: #223;
}

.pager {
  display: flex;
  justify-content: center;
  margin-top: 20px;
}
</style>