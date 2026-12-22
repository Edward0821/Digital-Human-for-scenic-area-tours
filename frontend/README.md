# digital-human-frontend · 前端工程

景区导览服务 AI 数字人系统（第 7 组）前端工程：Vite + Vue3 + Vue Router + Element Plus + ECharts，含 axios 统一封装、ESLint + Prettier 规范、前后端联调代理。页面：首页 / 游客问答（RAG + 数字人 2D 形象 + 语音全链）/ 实时聊天 WebSocket / 全文搜索（ES 高亮 + 最近搜索）/ 景点点赞与推荐位 / 数据大屏 / 管理后台（权限 / 审计 / 满意度报告 / 大屏 / 分片上传演示）。

## 环境要求

- Node.js 20.19+ 或 22+（本仓库开发环境：Node 22）
- npm 10+

## 快速启动

```bash
cd frontend
npm install          # 国内网络慢可用：npm install --registry=https://registry.npmmirror.com
npm run dev          # 打开 http://localhost:5173
```

## 常用脚本

| 命令 | 作用 |
|------|------|
| `npm run dev` | 本地开发服务器（5173 端口，/api 代理到 8080） |
| `npm run build` | 生产构建（输出 dist/） |
| `npm run preview` | 预览构建产物 |
| `npm run lint` | ESLint 检查 |
| `npm run format` | Prettier 格式化 src/ |

## 前后端联调

- `vite.config.js` 已配置代理：前端所有 `/api` 请求转发到 `http://localhost:8080`（后端 Spring Boot），`/ws` 转发 WebSocket
- 登录后统一进入首页；管理端功能经顶部导航的动态菜单进入

## 目录结构

```
frontend
├── index.html
├── vite.config.js          # Vite 配置（含 /api 与 /ws 代理）
├── eslint.config.js        # ESLint flat config
├── .prettierrc.json        # Prettier 规范
└── src
    ├── main.js             # 应用入口
    ├── App.vue             # 布局（顶部导航 + 全局渐变主题）
    ├── assets/main.css     # 全局样式
    ├── router/index.js     # 路由（游客端 / 管理端）
    ├── api
    │   └── http.js         # axios 封装（统一处理 Result{code,message,data}，/api/v1 前缀）
    ├── utils/track.js      # TRK-1 行为埋点（曝光/点赞/停留时长 → Kafka）
    └── views               # 页面组件（问答 / 聊天 / 搜索 / 大屏 / 管理端各页）
```

## 接口约定

- 统一前缀 `/api/v1`，代理转发到后端 8080
- 后端统一响应 `Result{code, message, data, traceId}`：code=0 成功，非 0 为业务错误
- `http.js` 响应拦截器自动解包：`biz.code !== 0` 即 reject；成功返回 data

## 代码规范

- 遵循《项目代码规范与协作规范》（仓库 docs/ 目录）
- 提交前执行 `npm run lint` 通过

## 分支说明

本工程按功能分支开发，通过 PR 合入 `main`，不直接推送 `main`。
