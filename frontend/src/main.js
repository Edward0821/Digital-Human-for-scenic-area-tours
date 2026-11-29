import { createApp } from 'vue'
import App from './App.vue'
import router from './router'
import { initTrack } from './utils/track'
import './assets/main.css'

initTrack(router) // 行为埋点：绑定路由停留计时（第十二周任务 B2，失败静默不阻塞）

createApp(App).use(router).mount('#app')
