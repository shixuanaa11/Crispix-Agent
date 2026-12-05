# Crispix Agent Frontend — Next.js 16 + React 19 项目守则与编码规范

本文件是 `crispix-agent-frontend/` 的前端开发守则与编码规范。跨端规则请先阅读根目录 [../AGENTS.md](../AGENTS.md)。

---

## 1. 技术栈与项目命令

- **框架**：Next.js `16.1.6`（App Router + Turbopack）、React `19.2.0`、Node.js `20.9+`
- **UI 与样式**：Ant Design `6`、`@ant-design/x`、`@ant-design/x-markdown`、Tailwind CSS `4`
- **状态与网络**：Redux Toolkit（`src/store/`）、Axios（`src/utils/request.js`）、`@microsoft/fetch-event-source`（`src/utils/querySSE.js`）
- **路径别名**：统一使用 `@/` 指向 `src/`（禁止超过两层的 `../../..` 相对路径）

```bash
npm install
npm run dev      # 本地开发 (http://localhost:3000)
npm run lint     # 提交前必跑 ESLint 检查
npm run build    # 生产构建 (next.config.mjs: output = "standalone")
```

---

## 2. Next.js 16 App Router 规范

1. **路由与 Proxy 约定**：
   - Next.js 16 使用 `src/proxy.js` 作为请求代理入口（替代旧版 `middleware.js`），**禁止再新建 `src/middleware.js`**。
   - 页面路由集中在 `src/app/zh/`（带顶部导航栏）与 `src/app/project/`（沉浸式 Agent 对话工作区）；受保护路由表统一维护在 `src/routes/config.js`。
2. **Server Component 与 Client Component 边界**：
   - App Router 下组件默认是 Server Component；仅当需要 React Hooks、浏览器 API、事件回调或 Redux 状态时才在文件顶部声明 `'use client'`。
   - 尽量将 `'use client'` 下沉到最小交互叶子组件，避免无必要地将整页布局标为客户端组件。
3. **SSR 与 Hydration 红线**：
   - **严禁在组件渲染体或 Redux `initialState` 中直接访问 `window`、`document`、`localStorage`**。
   - 依赖客户端状态（如 Token 检查、屏幕尺寸、随机初始文案）的逻辑必须放在 `useEffect` 或 `mounted` 守卫之后，确保 SSR 与首屏客户端渲染一致，杜绝 Hydration Mismatch。

---

## 3. React 19 编码与状态管理规范

1. **组件与 Hooks 守则**：
   - 全部使用函数组件；组件文件与组件名使用 `PascalCase`，工具函数/Hooks/API 使用 `camelCase`。
   - **避免滥用 `useEffect`**：能通过 props/state 直接计算出的派生数据不要再放进 `useState + useEffect` 同步。
   - 所有副作用（`window.addEventListener`、`setInterval`、SSE 连接）必须在 `useEffect` 的清理函数中注销或调用 `abort()`，防止内存泄漏与重复触发。
2. **状态分层**：
   - **全局共享态**（用户登录态 `authSlice`、项目全局状态 `projectSlice`）→ 放 Redux Toolkit。
   - **页面/组件局部态**（弹窗开关、表单输入、临时 Loading）→ 放 `useState` / `react-hook-form`（配合 `zod` 校验）。
3. **Ant Design 6 与样式**：
   - 布局与间距优先用 Tailwind CSS 4 工具类；复杂交互组件使用 Ant Design 6 / `@ant-design/x`，避免在 JSX 中堆砌大段内联 `style` 与全局样式污染。
   - 13 个独立图像工具的表单与参数定义统一收口在 `src/config/toolsConfig.js`，新增或修改工具优先改配置而非复制页面代码。

---

## 4. 统一鉴权、REST 与 SSE 规范（核心红线）

1. **单一鉴权配置源 (`@/config/auth`)**：
   - 所有开源版 / 商业版判断**必须**从 `src/config/auth.js` 导入 `IS_AUTH_ENABLED`、`IS_OPENSOURCE`、`OPENSOURCE_USER`、`getAuthHeaders()`。
   - **禁止**在业务组件或工具函数中直接读取 `process.env.NEXT_PUBLIC_AUTH_MODE` 或 `process.env.NEXT_PUBLIC_DEMO_MODE`。
   - **禁止删除** `LoginModal`、`InviteCodeModal`、`AccountManagementModal`、`AdminManagementModal` 等商业版组件，仅通过 `IS_AUTH_ENABLED` 控制显隐与触发。
2. **REST 请求规范 (`src/utils/request.js`)**：
   - 所有 HTTP 请求统一经 `src/api/*` 调用 `request` 实例，**禁止在组件里直接裸写 `fetch` 或新建未配拦截器的 `axios.create`**。
   - 后端基址统一读取 `process.env.NEXT_PUBLIC_API_BASE_URL || 'http://localhost:8080'`，严禁硬编码域名。
   - 拦截器已统一处理业务错误（`code !== 0`）与商业版 401 Token 刷新队列，页面层 `catch` 中不要重复弹出相同错误提示。
3. **SSE 流式规范 (`src/utils/querySSE.js`)**：
   - SSE 请求头统一复用 `getAuthHeaders()`，与 REST 保持完全一致的开源/商业鉴权规则。
   - 发起新对话或页面卸载前，必须先中止上一次连接的 `sseAbortRef.current?.()`；在 `handleError` 与 `handleClose` 中必须调用状态重置函数，防止输入框永久卡死在 Loading 状态。

---

## 5. 环境配置与交付自检

- 新增任何环境变量必须同步更新 `.env.example`，**严禁提交 `.env.local`**。
- 修改完成后自检：
  - [ ] `npm run lint` 无新增 Error？
  - [ ] 是否在 `NEXT_PUBLIC_AUTH_MODE=opensource` 下确认无登录弹窗、无 403、SSE 正常流式返回？
  - [ ] 是否保留了 `commercial` 模式的完整登录、Token 刷新与权限守卫逻辑？
