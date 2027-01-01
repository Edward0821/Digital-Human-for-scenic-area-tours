<script setup>
/**
 * 景点详情弹层（SPOT-2 公共组件）：首页卡片 / 搜索结果 / 个人中心"我的点赞"共用。
 * - 打开时按 itemId 拉 SPOT-2 详情（intro/history/culture）；
 *   拉取失败保留调用方传入的已知信息展示，不阻塞游客继续提问
 * - "问 AI 导览"跳 /chat 并预填问题（q=介绍一下{name}）
 */
import { ref, watch } from 'vue'
import { useRouter } from 'vue-router'
import { fetchSpotDetail } from '../api/spot'

const props = defineProps({
  modelValue: Boolean, // v-model 双向绑定显隐（Vue3 v-model 默认契约：modelValue / update:modelValue）
  itemId: { type: [String, Number], default: '' },
  name: { type: String, default: '' }, // 弹层标题：调用方传入，详情未返回前即显示
  intro: { type: String, default: '' }, // 可选：调用方已有的简介（如卡片 desc）
})
const emit = defineEmits(['update:modelValue'])
const router = useRouter()

const loading = ref(false)
const detail = ref(null)

watch(
  () => props.modelValue,
  async (v) => {
    if (!v) return
    detail.value = { intro: props.intro || '', history: null, culture: null }
    loading.value = true
    try {
      detail.value = await fetchSpotDetail(props.itemId)
    } catch {
      // 详情拉取失败：保留传入信息展示（游客仍可"问 AI 导览"继续追问）
    } finally {
      loading.value = false
    }
  },
)

function ask() {
  const q = props.name ? `介绍一下${props.name}` : ''
  router.push({ path: '/chat', query: q ? { q } : {} })
}
</script>

<template>
  <div v-if="modelValue" class="detail-mask" @click.self="emit('update:modelValue', false)">
    <div class="detail-dialog">
      <button class="detail-close" @click="emit('update:modelValue', false)">×</button>
      <h3>{{ name }}</h3>
      <p v-if="loading" class="detail-loading">加载中…</p>
      <template v-else-if="detail">
        <section v-if="detail.intro">
          <h4>简介</h4>
          <p>{{ detail.intro }}</p>
        </section>
        <section v-if="detail.history">
          <h4>历史沿革</h4>
          <p>{{ detail.history }}</p>
        </section>
        <section v-if="detail.culture">
          <h4>文化特色</h4>
          <p>{{ detail.culture }}</p>
        </section>
        <p v-if="!detail.intro && !detail.history && !detail.culture" class="detail-loading">
          暂无详情内容，可以问 AI 导览了解更多
        </p>
      </template>
      <button class="detail-ask" @click="ask">问 AI 导览</button>
    </div>
  </div>
</template>

<style scoped>
.detail-mask {
  position: fixed; inset: 0; background: rgba(20, 30, 50, .45);
  backdrop-filter: blur(3px);
  display: flex; align-items: center; justify-content: center; z-index: 50;
}
.detail-dialog {
  position: relative; width: min(560px, 92vw); max-height: 78vh; overflow: auto;
  background: #fff; border-radius: 18px; padding: 22px 24px; box-shadow: 0 8px 30px rgba(0,0,0,.2);
}
.detail-dialog h3 { margin: 0 0 10px; color: var(--ink); }
.detail-dialog h4 { margin: 12px 0 4px; font-size: 14px; color: var(--brand); }
.detail-dialog p { font-size: 13px; line-height: 1.7; color: var(--ink-2); margin: 0; }
.detail-loading { color: #99a; }
.detail-close {
  position: absolute; top: 12px; right: 14px; border: none; background: none;
  font-size: 22px; color: #99a; cursor: pointer; line-height: 1;
}
.detail-ask {
  margin-top: 16px; padding: 9px 22px; border: none; border-radius: 999px;
  background: linear-gradient(135deg, var(--brand), #5a8cf5); color: #fff; font-weight: 600;
  cursor: pointer; box-shadow: 0 4px 14px rgba(47, 111, 237, 0.3);
  transition: transform 0.15s;
}
.detail-ask:hover { transform: translateY(-1px); }
</style>
