/**
 * 登录态管理（localStorage 持久化 + reactive 全局状态）。
 * key 设计与后端 Sa-Token 口径对齐：Authorization: Bearer <tokenValue>。
 * authState 是全局响应式登录态：saveLogin/clearLogin 会同步更新它，
 * App 导航等组件直接读它即可随登录/登出自动刷新（SPA 内不重载页面）。
 *
 * 动态菜单（补强 K-1）：登录后调 PERM-1 权限资源列表（GET /permissions，接口现成），
 * 抽取 perm_code 存入 authState.perms + localStorage（dh_perms）——App 导航按它过滤渲染，
 * ADMIN 与 VISITOR 看到的菜单不同；刷新时模块加载即从 localStorage 同步恢复（首屏不闪、不丢），
 * 再静默重拉一遍（后台改权限后 F5 菜单即时变化，无需重新登录）。
 */
import { reactive } from 'vue'
import axios from 'axios'

const KEY_TOKEN = 'dh_token'
const KEY_REFRESH = 'dh_refresh_token'
const KEY_USER = 'dh_user'
const KEY_PERMS = 'dh_perms'

/** 全局响应式登录态（App.vue 等长期挂载组件从这里读） */
export const authState = reactive({
  user: null,
  loggedIn: false,
  admin: false,
  /** PERM-1 权限码集合（动态菜单数据源；空数组=无权限数据或非管理角色） */
  perms: [],
})

function refreshState() {
  const user = currentUser()
  authState.user = user
  authState.loggedIn = !!getToken() && !!user
  authState.admin = user?.role === 'ADMIN'
  authState.perms = loadCachedPerms()
}

export function saveLogin(data) {
  localStorage.setItem(KEY_TOKEN, data.tokenValue)
  localStorage.setItem(KEY_REFRESH, data.refreshToken || '')
  // 登录返回带用户信息；续期（/auth/refresh）只返回令牌对——不覆写已存用户，
  // 否则 dh_user 会被写成 {userId:undefined,...}，导航 undefined 且 ADMIN 入口消失
  if (data.userId != null) {
    localStorage.setItem(KEY_USER, JSON.stringify({
      userId: data.userId,
      username: data.username,
      role: data.role,
      nickname: data.nickname || null,
    }))
  }
  refreshState()
  // 登录成功即拉权限资源（fire-and-forget：菜单随 perms 响应式更新，不阻塞登录流程）
  fetchPermissions()
}

export function getToken() {
  return localStorage.getItem(KEY_TOKEN) || ''
}

export function getRefreshToken() {
  return localStorage.getItem(KEY_REFRESH) || ''
}

export function currentUser() {
  try {
    return JSON.parse(localStorage.getItem(KEY_USER)) || null
  } catch {
    return null
  }
}

export function isLoggedIn() {
  return !!getToken() && !!currentUser()
}

export function isAdmin() {
  return currentUser()?.role === 'ADMIN'
}

/** 更新本地登录态里的昵称（个人中心改名后同步导航显示，无需重新登录） */
export function setLocalNickname(nickname) {
  const user = currentUser()
  if (!user) return
  user.nickname = nickname
  localStorage.setItem(KEY_USER, JSON.stringify(user))
  refreshState()
}

export function clearLogin() {
  localStorage.removeItem(KEY_TOKEN)
  localStorage.removeItem(KEY_REFRESH)
  localStorage.removeItem(KEY_USER)
  localStorage.removeItem(KEY_PERMS)
  refreshState()
}

/** 从 localStorage 恢复权限码（刷新不丢：模块加载时同步执行，首屏菜单即正确） */
function loadCachedPerms() {
  try {
    const arr = JSON.parse(localStorage.getItem(KEY_PERMS))
    return Array.isArray(arr) ? arr : []
  } catch {
    return []
  }
}

/**
 * 拉取权限资源（PERM-1：GET /permissions）并抽取启用的 perm_code。
 * 用裸 axios 而非 http 实例：http.js 反向 import 本文件，走实例会循环依赖
 * （http.js 的 tryRefresh 同款规避）。后端统一口径 HTTP 200 + 业务码，
 * VISITOR 无 perm:manage 权限时业务码非 0 → 视为无管理权限，清空权限与缓存；
 * 网络失败则保留缓存（可用性优先），下次登录/刷新再拉。
 */
export async function fetchPermissions() {
  const token = getToken()
  if (!token) return []
  try {
    const res = await axios.get('/api/v1/permissions', {
      headers: { Authorization: `Bearer ${token}` },
      timeout: 10000,
    })
    const biz = res.data
    if (biz && typeof biz === 'object' && typeof biz.code === 'number' && biz.code !== 0) {
      localStorage.removeItem(KEY_PERMS)
      authState.perms = []
      return []
    }
    const list = biz?.data
    const codes = Array.isArray(list)
      ? [...new Set(list.filter((p) => p && p.status === 1 && p.permCode).map((p) => p.permCode))]
      : []
    localStorage.setItem(KEY_PERMS, JSON.stringify(codes))
    authState.perms = codes
    return codes
  } catch {
    // 网络失败：保留缓存，下次再拉（菜单仍按缓存渲染，不丢）
    return authState.perms
  }
}

// 模块加载：同步恢复登录态与权限缓存；已登录则静默重拉权限（后台改权限后 F5 即生效）
refreshState()
if (authState.loggedIn) fetchPermissions()
