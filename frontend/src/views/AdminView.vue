<script setup>
/**
 * 管理后台门户（第十五周升级：占位骨架 → 真实门户）。
 *
 * 口径：
 * - 游客感受度报告 / 数据大屏：已交付模块，卡片直达（router-link）；
 * - 知识库管理：调 GET /admin/rag/status 回显 RAG 索引实时状态（切片数/就绪标志/模型），
 *   答辩讲点：56 片语料切片 + Qwen3 embedding + DeepSeek 生成，是组长主讲模块；
 * - 数字人形象管理：调 GET /dicts/{type} 回显字典消费实况（卡 A-3"公共功能字典化，
 *   不硬编码"）——管理端改 sys_dict 后此处计数即时变化；
 * - 两个状态卡失败静默降级为"未就绪"（与全站失败静默口径一致），绝不阻塞页面。
 */
import { onMounted, ref } from 'vue'
import { http } from '../api/http'

const ragStatus = ref(null) // { ready, indexedDocs, embeddingModel, llmModel, ... }
const appearanceCount = ref(null) // DH_APPEARANCE 字典项数
const voiceCount = ref(null) // VOICE_STYLE 字典项数

onMounted(async () => {
  const [rag, ap, vc] = await Promise.allSettled([
    http.get('/admin/rag/status'),
    http.get('/dicts/DH_APPEARANCE'),
    http.get('/dicts/VOICE_STYLE'),
  ])
  if (rag.status === 'fulfilled') ragStatus.value = rag.value?.data?.data || null
  if (ap.status === 'fulfilled') appearanceCount.value = ap.value?.data?.data?.list?.length ?? 0
  if (vc.status === 'fulfilled') voiceCount.value = vc.value?.data?.data?.list?.length ?? 0
})
</script>

<template>
  <section class="admin">
    <h1 class="page-title">管理后台</h1>
    <p class="desc">
      四大模块与《需求分析文档》功能架构图对应——报告与大屏点击直达，知识库与形象配置显示实时状态。
    </p>
    <div class="grid">
      <!-- 知识库管理：RAG 索引实时状态（不跳转，状态即画面） -->
      <div class="card">
        <h3>知识库管理 <span class="tag" :class="ragStatus?.ready ? 'ok' : 'off'">
          {{ ragStatus ? (ragStatus.ready ? '就绪' : '未就绪') : '加载中' }}
        </span></h3>
        <p>讲解词、文史资料、FAQ 上传后按 300~500 字切片，向量化入 Redis RediSearch（HNSW）供问答检索增强。</p>
        <div class="stats" v-if="ragStatus">
          <span>语料切片 <b>{{ ragStatus.indexedDocs ?? '—' }}</b> 片</span>
          <span>向量维度 <b>{{ ragStatus.dim }}</b></span>
          <span class="model">embedding {{ ragStatus.embeddingModel }} · 生成 {{ ragStatus.llmModel }}</span>
        </div>
        <div class="stats" v-else><span class="off">状态加载中（需 ADMIN 登录）</span></div>
      </div>

      <!-- 数字人形象管理：字典消费实况 -->
      <div class="card">
        <h3>数字人形象管理 <span class="tag ok">字典驱动</span></h3>
        <p>形象与声音风格由 sys_dict 字典表驱动（公共功能字典化，不硬编码），聊天页下拉即时消费。</p>
        <div class="stats" v-if="appearanceCount !== null">
          <span>可选形象 <b>{{ appearanceCount }}</b> 种</span>
          <span>声音风格 <b>{{ voiceCount }}</b> 种</span>
        </div>
        <div class="stats" v-else><span class="off">字典加载中</span></div>
      </div>

      <!-- 游客感受度报告：直达 -->
      <router-link class="card link" to="/report">
        <h3>游客感受度报告 <span class="go">→</span></h3>
        <p>总评价数与好评率（QA-2）、近 14 天满意度趋势、差评问题 Top5 × 热门问题交叉定位。</p>
      </router-link>

      <!-- 数据大屏：直达 -->
      <router-link class="card link" to="/dashboard">
        <h3>数据大屏 <span class="go">→</span></h3>
        <p>今日 PV、累计问答数、端到端平均延迟、近 7 天问答量（ECharts）与满意度分布环形图，60 秒自动刷新。</p>
      </router-link>
    </div>
  </section>
</template>

<style scoped>
.admin {
  max-width: 960px;
  margin: 0 auto;
}

.desc {
  color: #667;
}

.grid {
  display: grid;
  grid-template-columns: repeat(2, 1fr);
  gap: 16px;
}

.card {
  display: block;
  border: 1px solid #dde3ec;
  border-radius: 8px;
  padding: 16px;
  background: #fff;
  color: inherit;
  text-decoration: none;
}

.card.link {
  cursor: pointer;
  transition: border-color 0.15s, box-shadow 0.15s;
}

.card.link:hover {
  border-color: #2f6fed;
  box-shadow: 0 2px 10px rgba(47, 111, 237, 0.12);
}

.card h3 {
  margin: 0 0 8px;
  font-size: 16px;
  display: flex;
  align-items: center;
  gap: 8px;
}

.card p {
  margin: 0;
  color: #556;
  font-size: 13px;
  line-height: 1.7;
}

.go {
  color: #2f6fed;
}

.tag {
  font-size: 12px;
  font-weight: 500;
  padding: 1px 8px;
  border-radius: 999px;
}

.tag.ok {
  color: #1fa667;
  background: #e8f6ef;
}

.tag.off {
  color: #8a94a6;
  background: #f0f2f6;
}

.stats {
  margin-top: 10px;
  padding-top: 10px;
  border-top: 1px dashed #e3e8f0;
  display: flex;
  flex-wrap: wrap;
  gap: 6px 14px;
  font-size: 12px;
  color: #667;
}

.stats b {
  color: #1f3a5f;
  font-size: 14px;
}

.model {
  width: 100%;
  color: #8a94a6;
}

.off {
  color: #8a94a6;
}
</style>
