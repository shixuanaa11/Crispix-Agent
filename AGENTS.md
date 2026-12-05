# Crispix Agent — 项目总体守则与开发规范

本文件是 `Crispix-Agent` 仓库的顶层项目守则与跨端协作规范，所有人类开发者与 AI 编程助手在修改代码前必须遵守。子项目语言与框架级规范请进一步阅读：

- **前端（Next.js 16 + React 19）**：[crispix-agent-frontend/AGENTS.md](crispix-agent-frontend/AGENTS.md)
- **后端（Java 17 + Spring Boot 3.2.2）**：[crispix-agent-backend/AGENTS.md](crispix-agent-backend/AGENTS.md)

---

## 1. 仓库架构与服务边界

| 目录 | 服务定位 | 技术栈 | 默认端口 |
| :--- | :--- | :--- | :--- |
| `crispix-agent-frontend/` | Web 前端应用 | Next.js 16、React 19、Ant Design 6、Tailwind CSS 4、Redux Toolkit | `:3000` |
| `crispix-agent-backend/` | 核心后端与多智能体引擎 | Java 17、Spring Boot 3.2.2、MyBatis-Flex、MySQL 8、Redis 6 | `:8080` |
| `crispix-tool/` | 搜索、抓取与沙箱网关（可选） | Python 3.11+、FastAPI | `:8000` |
| `docs/` | 产品文档、架构说明、评估报告与截图资源 | Markdown / PNG（只读参考，不参与运行） | — |

### 两条独立业务线（严格保持边界）
1. **智能体对话线**：`/zh/agent` → `/project?projectId=<id>` → 后端 `POST /web/api/v1/gpt/queryAgentStreamIncr`（SSE）与 `POST /AutoAgent`（ReAct / Plan-Solve）。
2. **独立图像工具线**：`/zh/tool/[toolId]` → 后端 `POST /tool/*`（13 个异步任务工具，提交后轮询结果；不由 Agent 调度）。

---

## 2. 开源版 vs 商业版统一规则（核心红线）

项目同时支持**开源版（免登录体验）**与**商业版（完整鉴权与会员体系）**，**严禁删除商业版鉴权代码**，必须通过单一真源配置切换：

| 端 | 单一配置源 | 环境变量 / 配置项 | `opensource`（开源版） | `commercial`（商业版，代码默认） |
| :--- | :--- | :--- | :--- | :--- |
| 后端 | `crispix-agent-backend/.../config/AuthProperties.java` | `crispix.auth.mode` | 跳过 JWT 与 `@RequireMember`，注入 `demo-user`（保留 `@RequireAdmin` 防护） | 强制校验 JWT、短信登录与全部权限注解 |
| 前端 | `crispix-agent-frontend/src/config/auth.js` | `NEXT_PUBLIC_AUTH_MODE` | REST/SSE 免附带 Token、跳过 401 刷新与 403 守卫、自动注入 `OPENSOURCE_USER`、隐藏商业版账号/邀请码/登出入口 | 完整启用 Bearer Token、401 刷新、路由守卫与登录/会员 UI |

**强制要求**：
- 任何新增鉴权或版本分支，后端必须注入 `AuthProperties`，前端必须导入 `@/config/auth`，**禁止**在业务文件中散落读取配置。
- 修改鉴权相关逻辑后，必须确认 `opensource` 与 `commercial` 两种模式均正常工作。

---

## 3. 前后端统一接口契约

- **REST 响应格式**：统一返回 `{ "code": 0, "data": ..., "message": "success", "description": "" }`。
  - `code === 0` 表示业务成功；非 `0` 为业务错误，前端提示优先级：`description` → `message` → 默认文案。
  - 常见错误码见后端 `ErrorCode.java`（如 `40100` 未登录、`40101` 无权限、`40102` 非会员、`40901` 任务执行中、`42900` 限流）。
- **SSE 流式通信**：流式对话走 `POST /web/api/v1/gpt/queryAgentStreamIncr`，断线续看走 `GET /web/api/v1/gpt/stream/events?sessionId=...&sinceSeq=...`。
- **v1.0 维护态边界**：本项目前后端流式协议采用自研 SSE + `@ant-design/x`；除非明确立项重构，**禁止擅自更换通信协议栈或重写核心 UI 框架**。

---

## 4. 安全与配置守则

1. **严禁提交任何密钥或本地配置文件**：`application.yml`、`.env`、`.env.local`、`crispix-tool/.env` 均已加入 `.gitignore`。
2. **模板同步义务**：任何新增配置项或环境变量，必须同步更新对应的 `*.example` 模板文件并填写清晰注释与安全占位符。
3. **禁止硬编码地址**：后端接口域名、服务端口统一通过配置文件或环境变量注入，禁止在代码中写死生产或本地域名。

---

## 5. Git 提交规范与变更自检

### Commit 规范（Conventional Commits）
格式：`type(scope): subject`
- `type`：`feat` | `fix` | `refactor` | `docs` | `style` | `test` | `chore`
- `scope`：`agent` | `tool` | `auth` | `frontend` | `backend` | `memory` | `skill` | `demo`
- 示例：`refactor(auth): unify opensource and commercial auth mode`

### 变更前/后自检清单
- [ ] 是否破坏了 `opensource` / `commercial` 任一模式？
- [ ] 是否误改或泄露了本地敏感配置文件？
- [ ] 后端表结构变更是否同步更新了 `crispix-agent-backend/sql/schema.sql`？
- [ ] 注释与文档是否与最新代码逻辑一致，无残留注释掉的废代码？
