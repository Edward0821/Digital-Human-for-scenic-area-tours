<script setup>
import { computed } from 'vue'
import { RouterLink, RouterView, useRouter } from 'vue-router'
import { authState, clearLogin } from './api/auth'
import { http } from './api/http'

const router = useRouter()

function logout() {
  http.post('/auth/logout').catch(() => {}).finally(() => {
    clearLogin()
    router.push('/login')
  })
}

/**
 * 动态菜单（补强 K-1）：导航由后端权限数据驱动渲染。
 * - 公共项：游客问答/搜索/聊天，所有访客可见（路由本身不加守卫，老师场景即游客可用）
 * - 管理项：PERM-1（GET /permissions）返回的 perm_code 决定是否渲染，
 *   映射与 sys_permission 数据一致（menu:admin→/admin、file:manage→/files、
 *   perm:manage→/perm、log:audit→/audit、rpt:view→/dashboard+/report）
 * - 权限数据缺失时按 ADMIN 角色回退（PERM-1 拉取失败不丢菜单，可用性兜底）
 * - 未登录/VISITOR：管理项全部隐藏——切换角色登录菜单即变化（演示画面）
 * 真正的鉴权在后端 Sa-Token 注解（前端不可信，slide15 口诀），本过滤只是体验层。
 */
const PUBLIC_NAV = [
  { to: '/', label: '游客问答' },
  { to: '/search', label: '景点搜索' },
  { to: '/chat', label: '实时聊天' },
]

const ADMIN_NAV = [
  { to: '/admin', label: '管理后台', perm: 'menu:admin' },
  { to: '/files', label: '文件存储', perm: 'file:manage' },
  { to: '/perm', label: '权限管理', perm: 'perm:manage' },
  { to: '/audit', label: '审计中心', perm: 'log:audit' },
  { to: '/dashboard', label: '数据大屏', perm: 'rpt:view' },
  { to: '/report', label: '满意度报告', perm: 'rpt:view' },
]

const navItems = computed(() => {
  const hasPermData = authState.perms.length > 0
  const adminItems = ADMIN_NAV.filter((it) => {
    if (!authState.loggedIn) return false
    return hasPermData ? authState.perms.includes(it.perm) : authState.admin
  })
  return [...PUBLIC_NAV, ...adminItems]
})
</script>

<template>
  <div class="layout">
    <header class="header">
      <span class="brand">景区导览服务 AI 数字人系统（第 7 组）</span>
      <nav>
        <RouterLink v-for="it in navItems" :key="it.to" :to="it.to">{{ it.label }}</RouterLink>
        <span v-if="authState.loggedIn" class="user-area">
          {{ authState.user.username }}（{{ authState.user.role }}）
          <a href="#" @click.prevent="logout">退出</a>
        </span>
        <RouterLink v-else to="/login">登录 / 注册</RouterLink>
      </nav>
    </header>
    <main class="main">
      <RouterView />
    </main>
  </div>
</template>

<style scoped>
.layout {
  min-height: 100vh;
  display: flex;
  flex-direction: column;
  /* 视觉美化：全局渐变铺满整屏（fixed 不随滚动位移），各页面共用一体无边界 */
  background:
    radial-gradient(1000px 420px at 15% 0%, rgba(47, 111, 237, 0.14), transparent 60%),
    radial-gradient(900px 420px at 85% 10%, rgba(31, 163, 118, 0.12), transparent 60%),
    linear-gradient(180deg, #eef3fb 0%, #f7f9fc 100%);
  background-attachment: fixed;
}

.header {
  display: flex;
  justify-content: space-between;
  align-items: center;
  padding: 0 24px;
  height: 56px;
  background: #1f3a5f;
  color: #fff;
}

.brand {
  font-weight: 600;
}

nav a, nav .user-area {
  color: #cdd9ea;
  margin-left: 16px;
  text-decoration: none;
}

nav .user-area a {
  color: #ffd479;
  margin-left: 8px;
}

nav a.router-link-active {
  color: #fff;
  font-weight: 600;
}

.main {
  flex: 1;
  padding: 24px 32px 40px;
}
</style>
