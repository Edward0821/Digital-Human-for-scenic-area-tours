import { createRouter, createWebHistory } from 'vue-router'
import HomeView from '../views/HomeView.vue'
import AdminView from '../views/AdminView.vue'
import FileView from '../views/FileView.vue'
import LoginView from '../views/LoginView.vue'
import PermView from '../views/PermView.vue'
import AuditView from '../views/AuditView.vue'
import ChatView from '../views/ChatView.vue'
import DashboardView from '../views/DashboardView.vue'
import ReportView from '../views/ReportView.vue'
import SearchView from '../views/SearchView.vue'
import { isLoggedIn, isAdmin } from '../api/auth'

const router = createRouter({
  history: createWebHistory(import.meta.env.BASE_URL),
  routes: [
    {
      path: '/',
      name: 'home',
      component: HomeView,
    },
    {
      // 实时聊天：游客可用，不加权限守卫（第十一周任务 B1）
      path: '/chat',
      name: 'chat',
      component: ChatView,
    },
    {
      // 景点搜索（第十三周任务 B1）：游客公开——老师的场景就是"游客搜景点"，不加守卫
      path: '/search',
      name: 'search',
      component: SearchView,
    },
    {
      path: '/admin',
      name: 'admin',
      component: AdminView,
    },
    {
      path: '/files',
      name: 'files',
      component: FileView,
    },
    {
      path: '/login',
      name: 'login',
      component: LoginView,
    },
    {
      // 个人中心：昵称/密码自助修改（登录后可用，守卫为体验层，接口侧 Sa-Token 强校验）
      path: '/profile',
      name: 'profile',
      component: () => import('../views/ProfileView.vue'),
      meta: { requiresLogin: true },
    },
    {
      path: '/perm',
      name: 'perm',
      component: PermView,
      meta: { requiresAdmin: true }, // 权限管理页仅 ADMIN（第九周：服务端校验为主，前端守卫是体验层）
    },
    {
      // 审计中心三页面（第十二周任务 B1）：仅 ADMIN，守卫与 /perm 同款
      path: '/audit',
      name: 'audit',
      component: AuditView,
      meta: { requiresAdmin: true },
    },
    {
      // 数据大屏（第十三周追加三 RPT-3/4）：仅 ADMIN，接口侧另有 @SaCheckPermission("rpt:view")
      path: '/dashboard',
      name: 'dashboard',
      component: DashboardView,
      meta: { requiresAdmin: true },
    },
    {
      // 满意度报告页（第十五周追加 B RPT-5~7）：仅 ADMIN，守卫与 /dashboard 同款；
      // 接口侧建议复用 @SaCheckPermission("rpt:view")（契约见 docs/追加B-满意度报告页-交付说明-第7组.md）
      path: '/report',
      name: 'report',
      component: ReportView,
      meta: { requiresAdmin: true },
    },
  ],
})

// 路由守卫：仅做体验层拦截（真正的权限校验在后端 Sa-Token 注解——前端不可信，slide15 口诀）
router.beforeEach((to) => {
  if (to.meta.requiresAdmin && !isAdmin()) {
    return isLoggedIn() ? { path: '/' } : { path: '/login' }
  }
  if (to.meta.requiresLogin && !isLoggedIn()) {
    return { path: '/login', query: { redirect: to.fullPath } }
  }
  return true
})

export default router
