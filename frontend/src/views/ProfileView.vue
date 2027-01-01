<script setup>
/**
 * 个人中心（/profile）：游客自助维护资料与账号安全。
 * - 资料卡：用户名（只读）、昵称（可改，存游客档案 visitor 表）、邮箱；
 *   昵称同步 /auth/me 实时拉取（登录/改名后 header 药丸即时跟随）
 * - 密码卡：原密码 + 新密码 + 确认新密码；旧密码校验在后端（BCrypt matches），
 *   前端只做长度与一致性这两层体验校验
 * 接口：GET /auth/me、PUT /auth/profile、PUT /auth/password（统一走 http 实例，
 * 业务码≠0 已由拦截器转为 reject，err.message 即后端提示）
 */
import { onMounted, reactive, ref } from 'vue'
import { ElMessage } from 'element-plus'
import { http } from '../api/http'
import { setLocalNickname } from '../api/auth'

const loading = ref(false)
const me = reactive({ username: '', nickname: '', email: '' })

async function loadMe() {
  loading.value = true
  try {
    const { data: res } = await http.get('/auth/me')
    Object.assign(me, {
      username: res.data?.username || '',
      nickname: res.data?.nickname || '',
      email: res.data?.email || '',
    })
  } catch (e) {
    ElMessage.error(e?.message || '资料加载失败')
  } finally {
    loading.value = false
  }
}

// ---- 昵称 ----
const nickForm = reactive({ nickname: '' })
const savingNick = ref(false)

async function saveNickname() {
  const nickname = nickForm.nickname.trim()
  if (!nickname) return ElMessage.warning('昵称不能为空')
  if (nickname.length > 30) return ElMessage.warning('昵称最长 30 字符')
  savingNick.value = true
  try {
    await http.put('/auth/profile', { nickname })
    me.nickname = nickname
    setLocalNickname(nickname) // 同步 header 显示
    ElMessage.success('昵称已更新')
  } catch (e) {
    ElMessage.error(e?.message || '保存失败')
  } finally {
    savingNick.value = false
  }
}

// ---- 密码 ----
const pwdFormRef = ref()
const savingPwd = ref(false)
const pwdForm = reactive({ oldPassword: '', newPassword: '', confirm: '' })

const pwdRules = {
  oldPassword: [{ required: true, message: '请输入原密码', trigger: 'blur' }],
  newPassword: [
    { required: true, message: '请输入新密码', trigger: 'blur' },
    { min: 6, max: 64, message: '密码长度 6~64 位', trigger: 'blur' },
  ],
  confirm: [
    { required: true, message: '请再次输入新密码', trigger: 'blur' },
    {
      validator: (_rule, value, cb) =>
        value === pwdForm.newPassword ? cb() : cb(new Error('两次输入的密码不一致')),
      trigger: 'blur',
    },
  ],
}

async function savePassword() {
  await pwdFormRef.value.validate()
  savingPwd.value = true
  try {
    await http.put('/auth/password', {
      oldPassword: pwdForm.oldPassword,
      newPassword: pwdForm.newPassword,
    })
    ElMessage.success('密码已更新，下次登录请使用新密码')
    pwdForm.oldPassword = pwdForm.newPassword = pwdForm.confirm = ''
    pwdFormRef.value.clearValidate()
  } catch (e) {
    ElMessage.error(e?.message || '修改失败')
  } finally {
    savingPwd.value = false
  }
}

onMounted(loadMe)
</script>

<template>
  <div class="profile-view">
    <header class="page-head">
      <h2>个人中心</h2>
      <p class="sub">管理你的资料与账号安全</p>
    </header>

    <div class="cards">
      <section class="card">
        <h3>基本信息</h3>
        <el-form label-width="80px" :disabled="loading">
          <el-form-item label="用户名">
            <el-input :model-value="me.username" disabled />
          </el-form-item>
          <el-form-item label="昵称">
            <div class="inline-row">
              <el-input
                v-model="nickForm.nickname"
                :placeholder="me.nickname || '设置昵称'"
                maxlength="30"
                show-word-limit
              />
              <el-button
                type="primary"
                :loading="savingNick"
                :disabled="!nickForm.nickname.trim()"
                @click="saveNickname"
              >
                保存
              </el-button>
            </div>
          </el-form-item>
          <el-form-item label="邮箱">
            <el-input :model-value="me.email || '未绑定'" disabled placeholder="未绑定" />
          </el-form-item>
        </el-form>
      </section>

      <section class="card">
        <h3>修改密码</h3>
        <el-form ref="pwdFormRef" label-width="100px" :model="pwdForm" :rules="pwdRules">
          <el-form-item label="原密码" prop="oldPassword">
            <el-input v-model="pwdForm.oldPassword" type="password" show-password autocomplete="off" />
          </el-form-item>
          <el-form-item label="新密码" prop="newPassword">
            <el-input v-model="pwdForm.newPassword" type="password" show-password autocomplete="off" />
          </el-form-item>
          <el-form-item label="确认新密码" prop="confirm">
            <el-input v-model="pwdForm.confirm" type="password" show-password autocomplete="off" />
          </el-form-item>
          <el-form-item>
            <el-button type="primary" :loading="savingPwd" @click="savePassword">更新密码</el-button>
          </el-form-item>
        </el-form>
      </section>
    </div>
  </div>
</template>

<style scoped>
.profile-view {
  max-width: 860px;
  margin: 0 auto;
}

.page-head h2 {
  margin: 0;
  font-size: 26px;
  letter-spacing: 1px;
  background: linear-gradient(100deg, var(--brand) 15%, #2e9e6b 85%);
  -webkit-background-clip: text;
  background-clip: text;
  color: transparent;
}
.sub { color: var(--ink-2); margin: 8px 0 20px; }

.cards { display: grid; grid-template-columns: 1fr 1fr; gap: 18px; }
@media (max-width: 760px) { .cards { grid-template-columns: 1fr; } }

.card {
  background: var(--card-bg);
  border: 1px solid var(--card-border);
  border-radius: var(--radius);
  box-shadow: var(--shadow-card);
  padding: 20px 22px;
}
.card h3 { margin: 0 0 16px; color: var(--ink); }

.inline-row { display: flex; gap: 10px; width: 100%; }
</style>
