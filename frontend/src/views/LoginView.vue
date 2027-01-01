<script setup>
/**
 * 登录/注册页（第九周：登录方式 ≥2 种 + 验证码 + 忘记密码）。
 * 三张卡：登录（密码方式/邮箱验证码方式 Tab 切换）、注册、忘记密码。
 * 密码方式：用户名 + 密码 + 图形验证码（点击图片刷新）；邮箱方式：邮箱 + 6 位码（60s 倒计时）。
 */
import { reactive, ref } from 'vue'
import { useRouter } from 'vue-router'
import { http } from '../api/http'
import { saveLogin } from '../api/auth'

const router = useRouter()
const mode = ref('login') // login | register | reset
const loginWay = ref('PASSWORD') // PASSWORD | EMAIL_CODE
const msg = ref('')
const ok = ref(false)

const captcha = ref({ captchaId: '', imageBase64: '' })
const emailCountdown = ref(0)

const loginForm = reactive({ username: '', password: '', captchaCode: '', email: '', emailCode: '' })
const regForm = reactive({ username: '', password: '', nickname: '', email: '' })
const resetForm = reactive({ email: '', emailCode: '', newPassword: '' })

/**
 * 即时校验（第十三周任务 B4·老师清单"输入即时校验，失焦即报，不等提交"）
 * 只做"格式/必填"这种前端能判的规则，业务校验仍由后端兜底；
 * 失焦触发，输入时清掉对应错误提示（不边打边红，避免吵）。
 */
const fieldErr = reactive({})
const EMAIL_RE = /^[\w.+-]+@[\w-]+(\.[\w-]+)+$/

const RULES = {
  username: (v) => (!v ? '请输入用户名' : v.length < 3 || v.length > 50 ? '用户名长度 3~50 字符' : ''),
  password: (v) => (!v ? '请输入密码' : v.length < 6 ? '密码至少 6 位' : ''),
  // 登录只查非空：老账号可能设过更短的密码，这里不能拿注册规则去拦人
  passwordLogin: (v) => (!v ? '请输入密码' : ''),
  email: (v) => (!v ? '请输入邮箱' : !EMAIL_RE.test(v) ? '邮箱格式不正确' : ''),
  emailOptional: (v) => (v && !EMAIL_RE.test(v) ? '邮箱格式不正确' : ''),
  code: (v) => (!v ? '请输入验证码' : ''),
  newPassword: (v) => (!v ? '请输入新密码' : v.length < 6 ? '密码至少 6 位' : ''),
}

/** 失焦校验：key 区分字段实例，rule 指定用哪条规则 */
function blurCheck(key, value, rule) {
  const text = RULES[rule](String(value ?? '').trim())
  if (text) fieldErr[key] = text
  else delete fieldErr[key]
}

/** 重新输入时先抹掉该字段的错误，避免"改对了还红着" */
function clearErr(key) {
  delete fieldErr[key]
}

/** 提交前统一过一遍（失焦没碰到的字段也能拦住） */
function validateAll(pairs) {
  let firstBad = ''
  pairs.forEach(([key, value, rule]) => {
    blurCheck(key, value, rule)
    if (!firstBad && fieldErr[key]) firstBad = fieldErr[key]
  })
  return firstBad
}

async function refreshCaptcha() {
  const { data: res } = await http.get('/auth/captcha')
  captcha.value = res.data
  loginForm.captchaCode = ''
}
refreshCaptcha()

async function sendEmailCode() {
  if (emailCountdown.value > 0) return
  const email = mode.value === 'reset' ? resetForm.email : loginForm.email
  if (!email) { msg.value = '请先填邮箱'; ok.value = false; return }
  try {
    await http.post('/auth/email-code', { email, scene: mode.value === 'reset' ? 'RESET' : 'LOGIN' })
    msg.value = '验证码已发送（10 分钟内有效；本机未配 SMTP 时看后端日志）'
    ok.value = true
    emailCountdown.value = 60
    const timer = setInterval(() => {
      if (--emailCountdown.value <= 0) clearInterval(timer)
    }, 1000)
  } catch (e) {
    msg.value = e.response?.data?.message || e.message
    ok.value = false
  }
}

function afterLogin(data) {
  saveLogin(data)
  // 登录后统一进首页，管理功能入口收进顶部导航（按权限动态渲染）
  // （动态菜单按权限渲染），不再按角色跳 /perm 直插管理页
  router.push('/')
}

async function doLogin() {
  const bad = loginWay.value === 'PASSWORD'
    ? validateAll([
        ['loginUsername', loginForm.username, 'username'],
        ['loginPassword', loginForm.password, 'passwordLogin'],
      ])
    : validateAll([
        ['loginEmail', loginForm.email, 'email'],
        ['loginCode', loginForm.emailCode, 'code'],
      ])
  if (bad) {
    msg.value = bad
    ok.value = false
    return
  }
  try {
    const body = loginWay.value === 'PASSWORD'
      ? { loginType: 'PASSWORD', username: loginForm.username, password: loginForm.password,
          captchaId: captcha.value.captchaId, captchaCode: loginForm.captchaCode }
      : { loginType: 'EMAIL_CODE', email: loginForm.email, emailCode: loginForm.emailCode }
    const { data: res } = await http.post('/auth/login', body)
    afterLogin(res.data)
  } catch (e) {
    msg.value = e.response?.data?.message || e.message
    ok.value = false
    if (loginWay.value === 'PASSWORD') refreshCaptcha()
  }
}

async function doRegister() {
  const bad = validateAll([
    ['regUsername', regForm.username, 'username'],
    ['regPassword', regForm.password, 'password'],
    ['regEmail', regForm.email, 'emailOptional'],
  ])
  if (bad) {
    msg.value = bad
    ok.value = false
    return
  }
  try {
    await http.post('/auth/register', regForm)
    msg.value = '注册成功，请登录'
    ok.value = true
    loginForm.username = regForm.username
    mode.value = 'login'
  } catch (e) {
    msg.value = e.response?.data?.message || e.message
    ok.value = false
  }
}

async function doReset() {
  const bad = validateAll([
    ['resetEmail', resetForm.email, 'email'],
    ['resetCode', resetForm.emailCode, 'code'],
    ['resetPassword', resetForm.newPassword, 'newPassword'],
  ])
  if (bad) {
    msg.value = bad
    ok.value = false
    return
  }
  try {
    await http.post('/auth/reset-password', resetForm)
    msg.value = '密码已重置，请用新密码登录'
    ok.value = true
    mode.value = 'login'
  } catch (e) {
    msg.value = e.response?.data?.message || e.message
    ok.value = false
  }
}
</script>

<template>
  <div class="login-wrap">
    <div class="login-panel">
      <!-- 品牌叙事区：填补宽屏下表单左侧的空旷，讲清"这是什么产品" -->
      <div class="brand-side">
        <svg class="side-logo" viewBox="0 0 24 24" aria-hidden="true">
          <path d="M3 20 L9 8 L13 14 L17 5 L21 20 Z" fill="url(#lgb)" />
          <defs>
            <linearGradient id="lgb" x1="0" y1="0" x2="1" y2="1">
              <stop offset="0" stop-color="#3b82c4" />
              <stop offset="1" stop-color="#2e9e6b" />
            </linearGradient>
          </defs>
        </svg>
        <h2 class="side-title">景区导览<br />AI 数字人系统</h2>
        <p class="side-slogan">会讲故事的山，等你来问——乐山大佛景区的智能导览伴侣</p>
        <ul class="side-features">
          <li>
            <span class="f-title">智能问答</span>
            <span class="f-desc">知识库检索增强，回答有据可依</span>
          </li>
          <li>
            <span class="f-title">全文搜索</span>
            <span class="f-desc">景点联想补全，关键字高亮</span>
          </li>
          <li>
            <span class="f-title">个性推荐</span>
            <span class="f-desc">根据你的浏览喜好推荐景点</span>
          </li>
        </ul>
      </div>

      <div class="card">
      <div class="brand-lockup">
        <svg class="brand-logo" viewBox="0 0 24 24" aria-hidden="true">
          <path d="M3 20 L9 8 L13 14 L17 5 L21 20 Z" fill="url(#lgl)" />
          <defs>
            <linearGradient id="lgl" x1="0" y1="0" x2="1" y2="1">
              <stop offset="0" stop-color="#3b82c4" />
              <stop offset="1" stop-color="#2e9e6b" />
            </linearGradient>
          </defs>
        </svg>
        <h1>景区导览 AI 数字人系统</h1>
      </div>
      <p class="subtitle">登录后可体验问答、搜索与个性化推荐</p>
      <div class="tabs">
        <button :class="{ active: mode === 'login' }" @click="mode = 'login'">登录</button>
        <button :class="{ active: mode === 'register' }" @click="mode = 'register'">注册</button>
        <button :class="{ active: mode === 'reset' }" @click="mode = 'reset'">忘记密码</button>
      </div>

      <!-- 登录：双方式 -->
      <div v-if="mode === 'login'">
        <div class="way-switch">
          <button :class="{ active: loginWay === 'PASSWORD' }" @click="loginWay = 'PASSWORD'">账号密码</button>
          <button :class="{ active: loginWay === 'EMAIL_CODE' }" @click="loginWay = 'EMAIL_CODE'">邮箱验证码</button>
        </div>
        <template v-if="loginWay === 'PASSWORD'">
          <input
            v-model="loginForm.username"
            placeholder="用户名"
            autocomplete="username"
            @input="clearErr('loginUsername')"
            @blur="blurCheck('loginUsername', loginForm.username, 'username')"
          />
          <p v-if="fieldErr.loginUsername" class="field-err">{{ fieldErr.loginUsername }}</p>
          <input
            v-model="loginForm.password"
            type="password"
            placeholder="密码"
            autocomplete="current-password"
            @input="clearErr('loginPassword')"
            @blur="blurCheck('loginPassword', loginForm.password, 'passwordLogin')"
          />
          <p v-if="fieldErr.loginPassword" class="field-err">{{ fieldErr.loginPassword }}</p>
          <div class="captcha-row">
            <input v-model="loginForm.captchaCode" placeholder="图形验证码" />
            <img v-if="captcha.imageBase64" :src="captcha.imageBase64" title="点击刷新" @click="refreshCaptcha" />
          </div>
        </template>
        <template v-else>
          <input
            v-model="loginForm.email"
            placeholder="注册时的邮箱"
            autocomplete="email"
            @input="clearErr('loginEmail')"
            @blur="blurCheck('loginEmail', loginForm.email, 'email')"
          />
          <p v-if="fieldErr.loginEmail" class="field-err">{{ fieldErr.loginEmail }}</p>
          <div class="captcha-row">
            <input v-model="loginForm.emailCode" placeholder="6 位邮箱验证码" />
            <button class="ghost" :disabled="emailCountdown > 0" @click="sendEmailCode">
              {{ emailCountdown > 0 ? emailCountdown + 's' : '发送验证码' }}
            </button>
          </div>
        </template>
        <button class="primary" @click="doLogin">登 录</button>
      </div>

      <!-- 注册 -->
      <div v-else-if="mode === 'register'">
        <input
          v-model="regForm.username"
          placeholder="用户名（3~50 字符）"
          autocomplete="username"
          @input="clearErr('regUsername')"
          @blur="blurCheck('regUsername', regForm.username, 'username')"
        />
        <p v-if="fieldErr.regUsername" class="field-err">{{ fieldErr.regUsername }}</p>
        <input
          v-model="regForm.password"
          type="password"
          placeholder="密码"
          autocomplete="new-password"
          @input="clearErr('regPassword')"
          @blur="blurCheck('regPassword', regForm.password, 'password')"
        />
        <p v-if="fieldErr.regPassword" class="field-err">{{ fieldErr.regPassword }}</p>
        <input v-model="regForm.nickname" placeholder="昵称（可选）" />
        <input
          v-model="regForm.email"
          placeholder="邮箱（可选，用于验证码登录/找回密码）"
          autocomplete="email"
          @input="clearErr('regEmail')"
          @blur="blurCheck('regEmail', regForm.email, 'emailOptional')"
        />
        <p v-if="fieldErr.regEmail" class="field-err">{{ fieldErr.regEmail }}</p>
        <button class="primary" @click="doRegister">注 册</button>
      </div>

      <!-- 忘记密码 -->
      <div v-else>
        <input
          v-model="resetForm.email"
          placeholder="注册时的邮箱"
          autocomplete="email"
          @input="clearErr('resetEmail')"
          @blur="blurCheck('resetEmail', resetForm.email, 'email')"
        />
        <p v-if="fieldErr.resetEmail" class="field-err">{{ fieldErr.resetEmail }}</p>
        <div class="captcha-row">
          <input v-model="resetForm.emailCode" placeholder="6 位邮箱验证码" />
          <button class="ghost" :disabled="emailCountdown > 0" @click="sendEmailCode">
            {{ emailCountdown > 0 ? emailCountdown + 's' : '发送验证码' }}
          </button>
        </div>
        <input
          v-model="resetForm.newPassword"
          type="password"
          placeholder="新密码"
          autocomplete="new-password"
          @input="clearErr('resetPassword')"
          @blur="blurCheck('resetPassword', resetForm.newPassword, 'newPassword')"
        />
        <p v-if="fieldErr.resetPassword" class="field-err">{{ fieldErr.resetPassword }}</p>
        <button class="primary" @click="doReset">重置密码</button>
      </div>

      <p v-if="msg" :class="ok ? 'ok' : 'err'">{{ msg }}</p>
      </div>
    </div>
  </div>
</template>

<style scoped>
/* 视觉美化：左右分栏（品牌叙事 + 表单卡）垂直居中撑满视口，窄屏自动折叠为单列 */
.login-wrap {
  display: flex;
  justify-content: center;
  align-items: center;
  min-height: calc(100vh - 60px); /* 视口高减导航，登录区占满首屏不显空 */
  padding: 24px 16px;
}

.login-panel {
  display: flex;
  align-items: center;
  gap: 56px;
  max-width: 960px;
  width: 100%;
}

/* 品牌叙事区 */
.brand-side { flex: 1; min-width: 0; }
.side-logo { width: 44px; height: 44px; }
.side-title {
  margin: 14px 0 10px;
  font-size: 30px;
  line-height: 1.3;
  letter-spacing: 1px;
  background: linear-gradient(100deg, var(--brand, #2f6fed) 15%, #2e9e6b 85%);
  -webkit-background-clip: text; background-clip: text; color: transparent;
}
.side-slogan { margin: 0 0 22px; font-size: 14px; color: var(--ink-2, #5b6b85); line-height: 1.7; }
.side-features {
  list-style: none; margin: 0; padding: 0;
  display: flex; flex-direction: column; gap: 12px;
}
.side-features li {
  display: flex; flex-direction: column; gap: 2px;
  padding-left: 14px; border-left: 3px solid rgba(47, 111, 237, 0.35);
}
.f-title { font-size: 14px; font-weight: 600; color: var(--ink, #1c2b45); }
.f-desc { font-size: 12px; color: var(--ink-2, #5b6b85); }

.card {
  width: 400px; flex-shrink: 0;
  background: var(--card-bg, #fff); border: 1px solid var(--card-border, #e3e8f0);
  border-radius: 18px; padding: 30px 28px; display: flex; flex-direction: column; gap: 12px;
  box-shadow: var(--shadow-hover, 0 8px 28px rgba(31, 58, 95, 0.10));
}

/* 窄屏：品牌区隐藏、表单居中（保表单可用优先） */
@media (max-width: 860px) {
  .brand-side { display: none; }
  .login-panel { justify-content: center; }
}
.brand-lockup { display: flex; align-items: center; justify-content: center; gap: 10px; }
.brand-logo { width: 30px; height: 30px; flex-shrink: 0; }
.card h1 {
  margin: 0; font-size: 19px; letter-spacing: 1px;
  background: linear-gradient(100deg, var(--brand, #2f6fed) 15%, #2e9e6b 85%);
  -webkit-background-clip: text; background-clip: text; color: transparent;
}
.card .subtitle { margin: 0 0 8px; font-size: 12px; color: var(--ink-2, #8a94a6); text-align: center; }
.tabs, .way-switch { display: flex; gap: 8px; }
.tabs button, .way-switch button {
  flex: 1; padding: 8px; border: 1px solid var(--card-border, #dbe2ee); background: #f6f8fb;
  color: var(--ink-2, #5b6b85);
  border-radius: 999px; cursor: pointer; font-size: 13px;
  transition: background 0.15s, color 0.15s, border-color 0.15s;
}
.tabs button:hover, .way-switch button:hover { color: var(--brand, #2f6fed); border-color: rgba(47, 111, 237, 0.35); }
.tabs button.active, .way-switch button.active {
  background: linear-gradient(135deg, #2f6fed, #5a8cf5); color: #fff; border-color: transparent;
  box-shadow: 0 2px 10px rgba(47, 111, 237, 0.3);
}
input {
  padding: 11px 13px; border: 1px solid var(--card-border, #dbe2ee); border-radius: 10px;
  font-size: 14px; box-sizing: border-box; width: 100%; color: var(--ink, #1c2b45);
  outline: none; background: rgba(255, 255, 255, 0.9);
  transition: border-color 0.15s, box-shadow 0.15s;
}
input:focus { border-color: var(--brand, #2f6fed); box-shadow: 0 0 0 3px rgba(47, 111, 237, 0.13); }
.captcha-row { display: flex; gap: 8px; align-items: center; }
.captcha-row input { flex: 1; }
.captcha-row img { height: 40px; border-radius: 8px; cursor: pointer; }
.primary {
  padding: 11px; border: none; border-radius: 999px; cursor: pointer;
  background: linear-gradient(135deg, #2f6fed, #5a8cf5); color: #fff; font-weight: 600; font-size: 14px;
  box-shadow: 0 4px 14px rgba(47, 111, 237, 0.32);
  transition: transform 0.15s, box-shadow 0.15s;
}
.primary:hover { transform: translateY(-1px); box-shadow: 0 6px 18px rgba(47, 111, 237, 0.4); }
.ghost {
  background: #fff; color: var(--brand, #2f6fed); border: 1px solid rgba(47, 111, 237, 0.4);
  border-radius: 999px; padding: 8px 12px; cursor: pointer; white-space: nowrap; font-size: 13px;
}
.ghost:hover:not(:disabled) { background: var(--brand-soft, #eef4fe); }
.ghost:disabled { opacity: 0.6; cursor: not-allowed; }
.ok { color: #1fa667; font-size: 13px; margin: 0; }
.err { color: #d93026; font-size: 13px; margin: 0; }
/* 失焦校验的行内错误：正常间距贴在框下方（负 margin 会让提示夹在两个输入框中间显挤） */
.field-err { color: #d93026; font-size: 12px; margin: -4px 0 0; line-height: 1.4; }
</style>
