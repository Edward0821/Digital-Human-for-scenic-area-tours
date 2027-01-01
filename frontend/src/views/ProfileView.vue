<script setup>
/**
 * 个人中心（/profile）：游客自助维护资料与账号安全。
 * - 基本信息卡：用户名（只读）、昵称（可改，存游客档案 visitor 表）、邮箱；
 *   昵称经 /auth/me 实时拉取，改名后 header 药丸即时跟随
 * - 密码卡：原密码 + 新密码 + 确认新密码；旧密码校验在后端（BCrypt matches），
 *   前端只做长度与一致性这两层体验校验
 * - 我的点赞：SPOT-5 点赞集合 × SPOT-1 景点名称映射，卡片可点开详情弹层（SPOT-2）
 * - 我的问答：QA-3 会话历史（登录按 userId，匿名按 sessionId），分页"加载更多"
 * 接口：GET /auth/me、PUT /auth/profile、PUT /auth/password（统一走 http 实例，
 * 业务码≠0 已由拦截器转为 reject，err.message 即后端提示）
 */
import { onMounted, reactive, ref } from 'vue'
import { ElMessage } from 'element-plus'
import { http } from '../api/http'
import { setLocalNickname } from '../api/auth'
import { fetchSpots } from '../api/spot'
import { getRecentViewed, clearRecentViewed, getTrackSessionId } from '../utils/track'
import { coverStyle } from '../utils/cover'
import SpotDetailDialog from '../components/SpotDetailDialog.vue'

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

// ---- 我的点赞（SPOT-5 点赞集合 × SPOT-1 名称映射，点击开详情弹层） ----
const likedSpots = ref([])
const detailVisible = ref(false)
const detailId = ref('')
const detailName = ref('')

function openSpot(s) {
  detailId.value = s.itemId
  detailName.value = s.name
  detailVisible.value = true
}

async function loadLikes() {
  try {
    const [{ data: likesRes }, spotsData] = await Promise.all([
      http.get('/scenic-spots/likes', { params: { sessionId: getTrackSessionId() } }),
      loadSpotNames(),
    ])
    const nameMap = spotsData
    likedSpots.value = (likesRes.data?.list || []).map((id) => ({
      itemId: String(id),
      name: nameMap.get(String(id)) || `景点 ${id}`,
    }))
  } catch {
    likedSpots.value = [] // 静默：点赞区留空态文案
  }
}

/** SPOT-1 拉全量景点做 itemId→名称映射（点赞/浏览历史共用，一次请求） */
let spotNamePromise = null
function loadSpotNames() {
  spotNamePromise =
    spotNamePromise ||
    fetchSpots({ page: 1, size: 100 }).then(
      (d) => new Map((d.list || []).map((s) => [String(s.spot_id), s.name])),
    )
  return spotNamePromise
}

// ---- 最近看过（trackClick 记录的本机浏览历史，localStorage 驱动） ----
const viewedSpots = ref([])

async function loadViewed() {
  const items = getRecentViewed()
  if (!items.length) {
    viewedSpots.value = []
    return
  }
  try {
    const nameMap = await loadSpotNames()
    viewedSpots.value = items.map((it) => ({
      itemId: it.itemId,
      name: nameMap.get(it.itemId) || `景点 ${it.itemId}`,
      ts: it.ts,
    }))
  } catch {
    viewedSpots.value = items.map((it) => ({ itemId: it.itemId, name: `景点 ${it.itemId}`, ts: it.ts }))
  }
}

function clearViewed() {
  clearRecentViewed()
  viewedSpots.value = []
}

// ---- 我的问答（QA-3：登录按 userId，匿名按 sessionId；分页加载更多） ----
const qaRecords = ref([])
const qaPage = ref(0)
const qaHasMore = ref(false)
const qaLoading = ref(false)
const QA_SIZE = 6

async function loadQa(nextPage = 1) {
  qaLoading.value = true
  try {
    const { data: res } = await http.get('/qa/records', {
      params: { sessionId: getTrackSessionId(), page: nextPage, size: QA_SIZE },
    })
    const list = res.data?.list || []
    // 卡 B-1 口径：seq 为空的旧行在聊天页按"跳过"处理；个人中心同样只展示有 seq 的行，
    // 避免同一问答与 WS 续传行重复出现
    const visible = list.filter((r) => r.seq != null)
    qaRecords.value = nextPage === 1 ? visible : [...qaRecords.value, ...visible]
    qaPage.value = nextPage
    qaHasMore.value = !!res.data?.has_more
  } catch {
    if (nextPage === 1) qaRecords.value = [] // 静默空态
  } finally {
    qaLoading.value = false
  }
}

function qaTime(t) {
  if (!t) return ''
  return String(t).replace('T', ' ').slice(0, 16)
}

onMounted(() => {
  loadMe()
  loadLikes()
  loadViewed()
  loadQa(1)
})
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

    <!-- 最近看过：本机真实点击历史（trackClick 记录，localStorage，最新在前，上限 12 个） -->
    <section class="wide-card">
      <div class="card-head">
        <h3>最近看过</h3>
        <el-link
          v-if="viewedSpots.length"
          type="danger"
          underline="never"
          class="clear-link"
          @click="clearViewed"
        >
          清空
        </el-link>
      </div>
      <p v-if="!viewedSpots.length" class="empty-tip">还没有浏览记录，点击景点卡片后会出现在这里</p>
      <div v-else class="liked-grid">
        <div v-for="s in viewedSpots" :key="s.itemId" class="liked-card" @click="openSpot(s)">
          <div class="liked-cover" :style="coverStyle(s.itemId, s.name)" aria-hidden="true"></div>
          <div class="liked-name">{{ s.name }}</div>
        </div>
      </div>
    </section>

    <!-- 我的点赞：点赞过的景点卡片，点击开详情（SPOT-5 × SPOT-1 名称映射） -->
    <section class="wide-card">
      <h3>我的点赞</h3>
      <p v-if="!likedSpots.length" class="empty-tip">还没有点赞的景点，去首页逛逛吧</p>
      <div v-else class="liked-grid">
        <div v-for="s in likedSpots" :key="s.itemId" class="liked-card" @click="openSpot(s)">
          <div class="liked-cover" :style="coverStyle(s.itemId, s.name)" aria-hidden="true"></div>
          <div class="liked-name">{{ s.name }}</div>
        </div>
      </div>
    </section>

    <!-- 我的问答：QA-3 会话历史（分页加载更多） -->
    <section class="wide-card">
      <h3>我的问答</h3>
      <p v-if="!qaRecords.length && !qaLoading" class="empty-tip">还没有提问记录，去问 AI 导览吧</p>
      <div v-else class="qa-list">
        <div v-for="r in qaRecords" :key="r.id" class="qa-item">
          <p class="qa-q">Q · {{ r.question }}</p>
          <p class="qa-a">{{ r.answer }}</p>
          <p class="qa-meta">
            <span>{{ qaTime(r.createdAt) }}</span>
            <span v-if="r.satisfaction === 'GOOD'" class="fb good">好评</span>
            <span v-else-if="r.satisfaction === 'BAD'" class="fb bad">差评</span>
          </p>
        </div>
      </div>
      <div v-if="qaHasMore" class="load-more">
        <el-button size="small" :loading="qaLoading" @click="loadQa(qaPage + 1)">加载更多</el-button>
      </div>
    </section>

    <!-- 景点详情弹层：SPOT-2 公共组件（"我的点赞"卡片点击打开） -->
    <SpotDetailDialog
      v-model="detailVisible"
      :item-id="detailId"
      :name="detailName"
    />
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

/* 我的点赞 / 我的问答：通栏卡片 */
.wide-card {
  background: var(--card-bg);
  border: 1px solid var(--card-border);
  border-radius: var(--radius);
  box-shadow: var(--shadow-card);
  padding: 20px 22px;
  margin-top: 18px;
}
.wide-card h3 { margin: 0 0 14px; color: var(--ink); }
.card-head { display: flex; align-items: baseline; justify-content: space-between; margin-bottom: 14px; }
.card-head h3 { margin: 0; }
.clear-link { font-size: 12px; }
.empty-tip { font-size: 13px; color: var(--ink-2); margin: 0; }

.liked-grid {
  display: grid; grid-template-columns: repeat(auto-fill, minmax(150px, 1fr)); gap: 12px;
}
.liked-card {
  border: 1px solid var(--card-border); border-radius: 12px; overflow: hidden;
  cursor: pointer; background: #fff; box-shadow: var(--shadow-card);
  transition: transform 0.18s, box-shadow 0.18s;
}
.liked-card:hover { transform: translateY(-3px); box-shadow: var(--shadow-hover); }
.liked-cover { height: 76px; }
.liked-name {
  padding: 9px 12px; font-size: 13px; font-weight: 600; color: var(--ink);
}

.qa-list { display: flex; flex-direction: column; gap: 10px; }
.qa-item {
  border: 1px solid var(--card-border); border-radius: 12px; padding: 12px 14px;
  background: rgba(255, 255, 255, 0.72);
}
.qa-q { margin: 0 0 6px; font-size: 13px; font-weight: 600; color: var(--ink); }
.qa-a {
  margin: 0 0 8px; font-size: 12px; line-height: 1.6; color: var(--ink-2);
  display: -webkit-box; -webkit-line-clamp: 3; -webkit-box-orient: vertical; overflow: hidden;
}
.qa-meta {
  margin: 0; font-size: 12px; color: var(--ink-2);
  display: flex; align-items: center; gap: 10px;
}
.fb { padding: 1px 8px; border-radius: 999px; font-size: 11px; }
.fb.good { background: #e8f6ee; color: #1d8a4e; }
.fb.bad { background: #fdecea; color: #b3261e; }
.load-more { text-align: center; margin-top: 12px; }
</style>
