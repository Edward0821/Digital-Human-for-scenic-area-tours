<script setup>
/**
 * 数字人面板（第十四周任务 A · DH-6 数字人展示位 · 2D 形象模式）
 *
 * 设计口径（对照任务文档与 docs/前端组件化标准-第7组.md）：
 * - 本期 2D 虚拟形象：静态立绘 + 说话中状态（CSS 呼吸灯两帧切换），零 GPU 依赖
 * - 语音播报：浏览器原生 speechSynthesis（零依赖），问答 AI 回复时自动播报
 * - 视频挂载位：预留 <video> 隐藏占位——后续 Wav2Lip AI 口型视频决议通过时零改结构接入
 * - 组件化：UI 用已注册的 Element Plus（el-card/el-switch/el-tag）组合，不新造轮子
 *
 * 素材来源：立绘为 AI 生成（本组自行生成，无第三方版权风险），文件 assets/digital-human-2d.png
 */
import { computed, onMounted, onUnmounted, ref } from 'vue'
import { http } from '../api/http'
import avatarImg from '../assets/digital-human-2d.png'

// ============ 说话状态（供 CSS 两帧动画与状态标签使用） ============
const speaking = ref(false)

// ============ 语音播报开关（浏览器要求用户手势后才能发声，默认开，进页面首次交互后即生效） ============
const voiceOn = ref(true)

// ============ 视频模式挂载位（本期隐藏占位，下周决议） ============
// 视频就绪后：把 Wav2Lip 产物 URL 赋给 videoSrc 并把 videoVisible 置 true 即可，结构零返工
const videoSrc = ref('')
const videoVisible = ref(false)

// ============ 字典驱动的形象/声音风格选择（卡 A-3：公共功能字典化，不硬编码） ============
// 下拉数据全部来自 DICT-1（GET /dicts/{dictType}）：管理端改 sys_dict → 刷新/重进本页即生效。
// 不在本地缓存字典数据——字典量小、直查成本低，缓存反而引入"改了不生效"的一致性问题。
const appearanceList = ref([]) // DH_APPEARANCE：[{code,name,sort}]
const voiceList = ref([]) // VOICE_STYLE：[{code,name,sort}]
const appearanceCode = ref('')
const voiceCode = ref('')

onMounted(async () => {
  // 两个字典并行拉取；失败静默（下拉留空置灰，不影响聊天主流程——与全局"失败静默"口径一致）
  const [ap, vc] = await Promise.allSettled([
    http.get('/dicts/DH_APPEARANCE'),
    http.get('/dicts/VOICE_STYLE'),
  ])
  if (ap.status === 'fulfilled') {
    // http 拦截器返回完整 axios response：response.data = Result 信封，信封.data 才是业务数据
    appearanceList.value = ap.value?.data?.data?.list || []
    appearanceCode.value = appearanceList.value[0]?.code || ''
  }
  if (vc.status === 'fulfilled') {
    voiceList.value = vc.value?.data?.data?.list || []
    voiceCode.value = voiceList.value[0]?.code || ''
  }
})

/** 当前形象项（用于展示名与动效风格切换） */
const currentAppearance = computed(
  () => appearanceList.value.find((d) => d.code === appearanceCode.value) || null,
)

/**
 * 形象 → 可见视觉反馈（切换形象立绘滤镜/光环色跟着变，不是只改名字）：
 * 经典形象 = 原图无滤镜；其余 code 由哈希派生色相——管理端新增字典项即刻拥有
 * 独立配色，前端零改动（与声音映射同一条"字典化不硬编码"口径）。
 */
function codeHue(code) {
  let h = 0
  for (const c of String(code || '')) h = (h * 31 + c.charCodeAt(0)) % 360
  return h
}
const appearanceVisual = computed(() => {
  const code = appearanceCode.value
  if (!code || /CLASSIC/i.test(code)) {
    return { filter: 'none', accent: '#2f6fed' } // 经典形象：原图 + 标准主色
  }
  const hue = codeHue(code)
  return {
    filter: `saturate(1.4) hue-rotate(${hue}deg) brightness(1.06)`,
    accent: `hsl(${hue}, 70%, 52%)`,
  }
})

/** 光环两档透明度（keyframes 里引用 CSS 变量实现换色） */
const haloVars = computed(() => {
  const a = appearanceVisual.value.accent
  return {
    '--halo-soft': a + '2e', // ≈18% 透明
    '--halo-strong': a + '6b', // ≈42% 透明
    '--halo-solid': a,
  }
})

/**
 * 声音风格 → 播报参数映射（真实行为，不是摆设）：
 * 字典 code 是音色名（zh-CN-XiaoxiaoNeural 等），浏览器 speechSynthesis 只有系统声优，
 * 所以把"风格"映射到 pitch/rate 参数上模拟音色差异：温柔→高音调慢语速，沉稳→低音调慢语速。
 * 未匹配到的 code 走默认参数（新增字典项无需改前端，降级合理）。
 */
function voiceParams(code) {
  if (/Xiaoxiao/i.test(code)) return { pitch: 1.25, rate: 1.0 } // 温柔女声
  if (/Yunxi/i.test(code)) return { pitch: 0.95, rate: 1.1 } // 亲和男声
  if (/Yunyang/i.test(code)) return { pitch: 0.85, rate: 0.95 } // 磁性男声
  return { pitch: 1.0, rate: 1.1 } // 默认
}

/** 从可用语音里挑一个中文声优（不同浏览器命名不同，挑不到就用默认） */
function pickZhVoice() {
  const voices = window.speechSynthesis?.getVoices?.() || []
  return voices.find((v) => /zh|Chinese|中文/i.test(v.lang + v.name)) || null
}

/**
 * 播报一段文本（问答 AI 回复时由 ChatView 调用；试听按钮 force=true 绕过开关）。
 * - 播报前 cancel 掉上一条（连问时旧播报立刻让位，不积压）
 * - speaking 状态绑定 utterance 生命周期：onstart 置 true，onend/onerror 复位
 * - 浏览器不支持 / 用户关闭开关 → 静默跳过，绝不影响聊天主流程（与全局"失败静默"口径一致）
 */
function speak(text, force = false) {
  if ((!voiceOn.value && !force) || !text) return
  const synth = window.speechSynthesis
  if (!synth) return // 老浏览器不支持：2D 形象照常展示，只是不发声
  synth.cancel()
  const u = new SpeechSynthesisUtterance(String(text))
  u.lang = 'zh-CN'
  // 声音风格来自字典（卡 A-3）：选中风格 → pitch/rate 参数，播报音色真实变化
  const params = voiceParams(voiceCode.value)
  u.rate = params.rate
  u.pitch = params.pitch
  const v = pickZhVoice()
  if (v) u.voice = v
  u.onstart = () => (speaking.value = true)
  u.onend = () => (speaking.value = false)
  u.onerror = () => (speaking.value = false)
  synth.speak(u)
}

/** 试听当前声音风格：固定短句立刻出声，切换风格后点一下即可对比音色差异（绕过语音开关） */
function previewVoice() {
  if (!voiceCode.value) return
  speak('您好，我是景区数字人小导，很高兴为您讲解乐山大佛。', true)
}

/** 切换语音开关时顺手停掉当前播报（关掉就闭嘴，状态复位） */
function toggleVoice(on) {
  if (!on) {
    window.speechSynthesis?.cancel()
    speaking.value = false
  }
}

// 离开页面时停播，避免声音跨页面残留
onUnmounted(() => {
  window.speechSynthesis?.cancel()
})

defineExpose({ speak })
</script>

<template>
  <el-card class="dh-panel" shadow="hover">
    <template #header>
      <div class="dh-header">
        <span>数字人导览员</span>
        <el-tag :type="speaking ? 'success' : 'info'" size="small" effect="light">
          {{ speaking ? '说话中…' : '待命中' }}
        </el-tag>
      </div>
    </template>

    <!-- 2D 形象：说话时做"呼吸灯 + 轻微起伏"两帧动效（CSS 实现，零 GPU）；
         形象字典切换 → 立绘滤镜与光环配色实时变化（可见反馈） -->
    <div class="dh-stage" :class="{ talking: speaking }" :style="haloVars">
      <img class="dh-avatar" :src="avatarImg" :style="{ filter: appearanceVisual.filter }" alt="数字人导览员 2D 形象" />
      <span class="dh-halo" aria-hidden="true"></span>
    </div>

    <div class="dh-foot">
      <span class="dh-name">
        {{ currentAppearance ? `小导 · ${currentAppearance.name}` : '小导 · 乐山景区' }}
      </span>
      <el-switch v-model="voiceOn" size="small" active-text="语音" @change="toggleVoice" />
    </div>

    <!-- 字典驱动的形象/声音风格（卡 A-3）：数据来自 DICT-1，管理端改 sys_dict 即时生效 -->
    <div class="dh-settings">
      <label class="dh-setting">
        <span>形象</span>
        <el-select
          v-model="appearanceCode"
          size="small"
          :disabled="!appearanceList.length"
          placeholder="字典加载中"
          style="width: 130px"
        >
          <el-option
            v-for="d in appearanceList"
            :key="d.code"
            :label="d.name"
            :value="d.code"
          />
        </el-select>
      </label>
      <label class="dh-setting">
        <span>声音风格</span>
        <span class="voice-ctl">
          <el-select
            v-model="voiceCode"
            size="small"
            :disabled="!voiceList.length"
            placeholder="字典加载中"
            style="width: 118px"
          >
            <el-option v-for="d in voiceList" :key="d.code" :label="d.name" :value="d.code" />
          </el-select>
          <button class="preview-btn" type="button" title="播一句固定短句，对比当前音色" @click="previewVoice">试听</button>
        </span>
      </label>
    </div>

    <!-- 视频模式挂载位（DH-6 暂定项）：AI 口型视频决议通过后填 videoSrc 即启用，结构不返工 -->
    <video v-if="videoVisible" class="dh-video" :src="videoSrc" autoplay loop muted playsinline></video>
  </el-card>
</template>

<style scoped>
.dh-panel { width: 236px; flex-shrink: 0; }
.dh-header { display: flex; align-items: center; justify-content: space-between; font-weight: 600; }

.dh-stage {
  position: relative; display: flex; justify-content: center;
  padding: 10px 0 4px;
}
.dh-avatar {
  width: 168px; height: auto; border-radius: 12px;
  transition: transform .3s ease;
}
/* 说话中：呼吸灯光环（颜色随形象字典 accent 变化）+ 形象轻微上下起伏 */
.dh-halo {
  position: absolute; inset: 6px 12px; border-radius: 14px;
  box-shadow: 0 0 0 0 var(--halo-soft, rgba(47, 111, 237, 0));
  pointer-events: none;
}
.dh-stage.talking .dh-avatar { animation: dh-bob 0.9s steps(2, jump-none) infinite; }
.dh-stage.talking .dh-halo { animation: dh-glow 1.4s ease-in-out infinite; }

@keyframes dh-bob {
  0% { transform: translateY(0); }
  50% { transform: translateY(-4px); }
  100% { transform: translateY(0); }
}
@keyframes dh-glow {
  0%, 100% { box-shadow: 0 0 6px 2px var(--halo-soft, rgba(47, 111, 237, 0.18)); }
  50% { box-shadow: 0 0 16px 6px var(--halo-strong, rgba(47, 111, 237, 0.42)); }
}

.dh-foot {
  display: flex; align-items: center; justify-content: space-between;
  margin-top: 8px; font-size: 13px; color: #8a94a6;
}
.dh-name { font-weight: 600; color: #4a5568; }

/* 字典驱动的形象/声音风格设置区（卡 A-3） */
.dh-settings {
  display: flex; flex-direction: column; gap: 6px;
  margin-top: 10px; padding-top: 10px; border-top: 1px dashed #e4e8f0;
}
.dh-setting {
  display: flex; align-items: center; justify-content: space-between;
  font-size: 12px; color: #8a94a6;
}
.voice-ctl { display: flex; align-items: center; gap: 6px; }
.preview-btn {
  padding: 3px 8px; border: 1px solid #bcd4f5; background: #f0f4fb; color: #2f6fed;
  border-radius: 6px; cursor: pointer; font-size: 12px; white-space: nowrap;
}
.preview-btn:hover { background: #e2ecfd; }
.preview-btn:active { transform: scale(0.95); }

/* 视频模式占位：启用后替代 2D 形象区域上方的展示（本期不可见） */
.dh-video { width: 100%; border-radius: 12px; margin-top: 8px; }
</style>
