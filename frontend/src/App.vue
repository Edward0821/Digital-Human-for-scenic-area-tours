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
      <RouterLink to="/" class="brand">
        <!-- 山形 logo（内联 SVG，离线安全）：与全站景区色系呼应 -->
        <svg class="brand-logo" viewBox="0 0 24 24" aria-hidden="true">
          <path d="M3 20 L9 8 L13 14 L17 5 L21 20 Z" fill="url(#lg)" />
          <defs>
            <linearGradient id="lg" x1="0" y1="0" x2="1" y2="1">
              <stop offset="0" stop-color="#3b82c4" />
              <stop offset="1" stop-color="#2e9e6b" />
            </linearGradient>
          </defs>
        </svg>
        <span class="brand-text">景区导览 AI 数字人系统</span>
      </RouterLink>
      <nav>
        <RouterLink v-for="it in navItems" :key="it.to" :to="it.to">{{ it.label }}</RouterLink>
        <span v-if="authState.loggedIn" class="user-area">
          <RouterLink to="/profile" class="profile-link">个人中心</RouterLink>
          <span class="user-chip">{{ authState.user.nickname || authState.user.username }}</span>
          <a href="#" @click.prevent="logout">退出</a>
        </span>
        <RouterLink v-else to="/login" class="login-cta">登录 / 注册</RouterLink>
      </nav>
    </header>
    <main class="main">
      <RouterView />
    </main>
  </div>
</template>

<style>
/* ── 全局设计变量（非 scoped，:root 必须全局才生效）：各页面卡片统一吃这套变量 ── */
:root {
  --brand: #2f6fed;
  --brand-soft: #eef4fe;
  --ink: #1c2b45;
  --ink-2: #5b6b85;
  --card-bg: #ffffff;
  --card-border: rgba(31, 58, 95, 0.08);
  --radius: 14px;
  --shadow-card: 0 1px 3px rgba(31, 58, 95, 0.06), 0 4px 16px rgba(31, 58, 95, 0.05);
  --shadow-hover: 0 4px 12px rgba(47, 111, 237, 0.16), 0 12px 32px rgba(31, 58, 95, 0.10);
}

/* 页面大标题统一渐变字（全站唯一标题样式，各页 h1/h2 挂 .page-title，不再各自为政） */
.page-title {
  background: linear-gradient(100deg, var(--brand) 15%, #2e9e6b 85%);
  -webkit-background-clip: text;
  background-clip: text;
  color: transparent;
}
</style>

<style scoped>
.layout {
  min-height: 100vh;
  display: flex;
  flex-direction: column;
  /* 全局渐变铺满整屏（fixed 不随滚动位移），各页面共用一体无边界 */
  background:
    radial-gradient(1000px 420px at 15% 0%, rgba(47, 111, 237, 0.14), transparent 60%),
    radial-gradient(900px 420px at 85% 10%, rgba(46, 158, 107, 0.12), transparent 60%),
    linear-gradient(180deg, #eef3fb 0%, #f7f9fc 100%);
  background-attachment: fixed;
}

/* ── 玻璃拟态导航：白底毛玻璃悬浮，替换原深蓝实底（更轻盈现代） ── */
.header {
  display: flex;
  justify-content: space-between;
  align-items: center;
  padding: 0 28px;
  height: 60px;
  position: sticky;
  top: 0;
  z-index: 30;
  background: rgba(255, 255, 255, 0.78);
  backdrop-filter: blur(14px);
  -webkit-backdrop-filter: blur(14px);
  box-shadow: 0 1px 0 rgba(31, 58, 95, 0.08), 0 4px 20px rgba(31, 58, 95, 0.06);
  color: var(--ink);
}

.brand {
  display: flex;
  align-items: center;
  gap: 10px;
  text-decoration: none;
  color: var(--ink);
}

.brand-logo {
  width: 26px;
  height: 26px;
}

.brand-text {
  font-weight: 700;
  font-size: 15px;
  letter-spacing: 0.5px;
}

nav {
  display: flex;
  align-items: center;
  gap: 4px;
  flex-wrap: wrap;
}

nav a {
  color: var(--ink-2);
  text-decoration: none;
  font-size: 14px;
  padding: 6px 12px;
  border-radius: 999px;
  transition: color 0.15s, background 0.15s;
}

nav a:hover {
  color: var(--brand);
  background: var(--brand-soft);
}

nav a.router-link-active {
  color: #fff;
  font-weight: 600;
  background: linear-gradient(135deg, #2f6fed, #2e9e6b);
  box-shadow: 0 2px 8px rgba(47, 111, 237, 0.30);
}

nav .user-area {
  display: inline-flex;
  align-items: center;
  gap: 8px;
  margin-left: 10px;
  font-size: 13px;
  color: var(--ink-2);
}

.user-chip {
  background: var(--brand-soft);
  color: var(--brand);
  border: 1px solid rgba(47, 111, 237, 0.22);
  border-radius: 999px;
  padding: 2px 10px;
  font-weight: 600;
}

.profile-link {
  color: var(--ink-2);
}

nav .user-area a {
  color: #b3541e;
  padding: 6px 8px;
}

nav .user-area a:hover {
  color: #d93026;
  background: #fdf0ee;
}

.login-cta {
  margin-left: 10px;
  color: #fff !important;
  font-weight: 600;
  background: linear-gradient(135deg, #2f6fed, #2456c4);
  padding: 7px 16px !important;
  border-radius: 999px;
  box-shadow: 0 2px 10px rgba(47, 111, 237, 0.35);
}

.main {
  flex: 1;
  padding: 28px 32px 44px;
}
</style>
