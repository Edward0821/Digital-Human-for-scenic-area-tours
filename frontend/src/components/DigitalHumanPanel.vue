<script setup>
/**
 * 数字人面板（第十四周任务 A · DH-6 数字人展示位 · 2D 形象模式）
 *
 * 设计口径（对照任务文档与 docs/前端组件化标准-第7组.md）：
 * - 本期 2D 虚拟形象：静态立绘 + 说话中状态（CSS 呼吸灯两帧切换），零 GPU 依赖
 * - 语音播报：云端 TTS（CosyVoice2 真音色，声音风格字典真实生效）→ 失败降级浏览器
 *   speechSynthesis（追加 C 原方案兜底）——两级播报链，降级不阻塞
 * - 视频挂载位：预留 <video> 隐藏占位——后续 Wav2Lip AI 口型视频决议通过时零改结构接入
 * - 组件化：UI 用已注册的 Element Plus（el-card/el-switch/el-tag）组合，不新造轮子
 *
 * 素材来源：立绘为 AI 生成（本组自行生成，无第三方版权风险），assets/digital-human-2d.png
 * 与 digital-human-lively.jpg（活泼形象，同一角色橙白制服设定）
 */
import { computed, onMounted, onUnmounted, ref } from 'vue'
import { http } from '../api/http'
import avatarImg from '../assets/digital-human-2d.png'
import livelyImg from '../assets/digital-human-lively.jpg'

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
 * 形象字典 code → 立绘文件（真换图，不是换色调）：
 * LIVELY → 活泼形象立绘（橙白制服）；CLASSIC → 经典立绘（蓝制服）；
 * 未知 code（管理端新增字典项）回退经典立绘——降级合理且不崩。
 */
const avatarSrc = computed(() =>
  /LIVELY/i.test(appearanceCode.value) ? livelyImg : avatarImg,
)

// ============ 云端 TTS（第十五周）：CosyVoice2 真音色 → 失败降级本地 speechSynthesis ============
let currentAudio = null

/** 停掉两条播报链的当前输出（云 TTS Audio + 本地 synth） */
function stopPlayback() {
  if (currentAudio) {
    currentAudio.pause()
    currentAudio = null
  }
  window.speechSynthesis?.cancel()
  speaking.value = false
}

/** 降级链：浏览器本地 speechSynthesis（云 TTS 不可用时兜底） */
function localSpeak(text) {
  const synth = window.speechSynthesis
  if (!synth) return // 老浏览器不支持：2D 形象照常展示，只是不发声
  const u = new SpeechSynthesisUtterance(String(text))
  u.lang = 'zh-CN'
  const voices = synth.getVoices?.() || []
  const v = voices.find((x) => /zh|Chinese|中文/i.test(x.lang + x.name))
  if (v) u.voice = v
  u.onstart = () => (speaking.value = true)
  u.onend = () => (speaking.value = false)
  u.onerror = () => (speaking.value = false)
  synth.speak(u)
}

/**
 * 播报一段文本（问答 AI 回复时由 ChatView 调用；试听按钮 force=true 绕过开关）。
 * 主链：GET /qa/tts（CosyVoice2 真音色，声音风格字典真实生效）→ mp3 交 <audio> 播放；
 * 云端失败（未配 key/超时）→ 降级浏览器本地 speechSynthesis，绝不阻塞聊天主流程。
 */
async function speak(text, force = false) {
  if ((!voiceOn.value && !force) || !text) return
  stopPlayback()
  speaking.value = true
  try {
    const q = encodeURIComponent(String(text).slice(0, 200))
    const resp = await fetch(`/api/v1/qa/tts?text=${q}&code=${encodeURIComponent(voiceCode.value)}`)
    if (!resp.ok) throw new Error(`tts-${resp.status}`)
    const url = URL.createObjectURL(await resp.blob())
    const audio = new Audio(url)
    const cleanup = () => {
      speaking.value = false
      URL.revokeObjectURL(url)
      if (currentAudio === audio) currentAudio = null
    }
    audio.onended = cleanup
    audio.onerror = cleanup
    currentAudio = audio
    await audio.play()
  } catch {
    localSpeak(text) // 降级：追加 C 原方案（本地声优 + pitch/rate 调参）
  }
}

/** 试听当前声音风格：固定短句立刻出声，切换风格后点一下即可对比云端真音色差异（绕过语音开关） */
function previewVoice() {
  if (!voiceCode.value) return
  speak('您好，我是 AI 导览小导，很高兴为您讲解乐山大佛。', true)
}

/** 切换语音开关时顺手停掉当前播报（关掉就闭嘴，状态复位） */
function toggleVoice(on) {
  if (!on) stopPlayback()
}

// 离开页面时停播，避免声音跨页面残留
onUnmounted(stopPlayback)

defineExpose({ speak })
</script>

<template>
  <el-card class="dh-panel" shadow="hover">
    <template #header>
      <div class="dh-header">
        <span>AI 导览员</span>
        <el-tag :type="speaking ? 'success' : 'info'" size="small" effect="light">
          {{ speaking ? '说话中…' : '待命中' }}
        </el-tag>
      </div>
    </template>

    <!-- 2D 形象：说话时做"呼吸灯 + 轻微起伏"两帧动效（CSS 实现，零 GPU）；
         形象字典切换真换立绘文件（CLASSIC 蓝制服 / LIVELY 橙白制服，未知 code 回退经典） -->
    <div class="dh-stage" :class="{ talking: speaking }">
      <img class="dh-avatar" :src="avatarSrc" alt="AI 导览员形象" />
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
          <button class="preview-btn" type="button" title="播一句固定短句，对比云端真音色" @click="previewVoice">试听</button>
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
/* 说话中：呼吸灯光环 + 形象轻微上下起伏（两帧感用 steps 节奏） */
.dh-halo {
  position: absolute; inset: 6px 12px; border-radius: 14px;
  box-shadow: 0 0 0 0 rgba(47, 111, 237, 0);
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
  0%, 100% { box-shadow: 0 0 6px 2px rgba(47, 111, 237, 0.18); }
  50% { box-shadow: 0 0 16px 6px rgba(47, 111, 237, 0.42); }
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
