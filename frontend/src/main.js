import { createApp } from 'vue'
import ElementPlus from 'element-plus'
import zhCn from 'element-plus/es/locale/lang/zh-cn'
import 'element-plus/dist/index.css'
import App from './App.vue'
import router from './router'
import { initTrack } from './utils/track'
import './assets/main.css'

initTrack(router) // 行为埋点：绑定路由停留计时（第十二周任务 B2，失败静默不阻塞）

// 组件库（第十三周任务 B3 组件化标准：UI 统一 Element Plus，新页面只组合不新造）
// 全量注册：课设体量下换来"任何页面直接写 el-* 无需逐个 import"；代价是包体略大（构建有 chunk 体积提示）
createApp(App).use(ElementPlus, { locale: zhCn }).use(router).mount('#app')