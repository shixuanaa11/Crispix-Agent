<div align="center">

# Crispix Agent Frontend

**Crispix 的 Web 前端。Crispix 是基于 [JoyAgent-JDGenie](https://github.com/jd-opensource/joyagent-jdgenie) 二次开发的图像开源智能体。**

[![Next.js](https://img.shields.io/badge/Next.js-16-black)](https://nextjs.org/)
[![React](https://img.shields.io/badge/React-19-149ECA)](https://react.dev/)
[![Ant Design](https://img.shields.io/badge/Ant%20Design-6-1677FF)](https://ant.design/)
[![Tailwind CSS](https://img.shields.io/badge/Tailwind%20CSS-4-06B6D4)](https://tailwindcss.com/)

</div>

Crispix 基于京东开源智能体二次开发。前端承载两条互不调用的业务线：

- **智能体**：在 `/zh/agent` 描述需求，进入对话页后通过 SSE 实时看到思考过程、工具调用和生成的图片。
- **图像工具**：13 个独立工具页。上传图片、填写参数、提交任务，然后轮询结果。

接口由 [crispix-agent-backend](../crispix-agent-backend/README.md) 提供。

上游仓库：[jd-opensource/joyagent-jdgenie](https://github.com/jd-opensource/joyagent-jdgenie)。

## 目录

- [界面](#界面)
- [页面](#页面)
- [技术栈](#技术栈)
- [目录结构](#目录结构)
- [环境要求](#环境要求)
- [快速开始](#快速开始)
- [配置](#配置)
- [与后端的交互](#与后端的交互)
- [图像工具](#图像工具)
- [相关文档](#相关文档)

## 界面

截图来自 [作品集/作品集图片](../作品集/作品集图片)。

<table>
  <tr>
    <td width="50%">
      <img src="../作品集/作品集图片/屏幕截图%202026-02-28%20121245.png" alt="首页" />
      <br /><sub>首页 <code>/zh</code></sub>
    </td>
    <td width="50%">
      <img src="../作品集/作品集图片/屏幕截图%202026-03-21%20191702.png" alt="智能体入口" />
      <br /><sub>智能体入口 <code>/zh/agent</code></sub>
    </td>
  </tr>
  <tr>
    <td width="50%">
      <img src="../作品集/作品集图片/屏幕截图%202026-01-24%20175741.png" alt="智能体对话页" />
      <br /><sub>对话页 <code>/project</code></sub>
    </td>
    <td width="50%">
      <img src="../作品集/作品集图片/屏幕截图%202026-03-03%20032818.png" alt="超清增强工具页" />
      <br /><sub>工具页 <code>/zh/tool/seedvr2</code></sub>
    </td>
  </tr>
</table>

## 页面

| 路径 | 内容 | 登录 |
|------|------|------|
| `/zh` | 首页 | 不需要 |
| `/zh/agent` | 智能体入口：输入需求、上传参考图、开关规划模式、选择工具，下方是最近项目 | 提交时需要 |
| `/project?projectId=<id>` | 智能体对话页：左侧消息流，右侧工作区展示产出图片和任务状态 | 需要 |
| `/zh/tool` | 工具箱：按分类浏览全部工具 | 不需要 |
| `/zh/tool/<toolId>` | 工具页：左侧参数表单，右侧结果；`?id=<taskId>` 打开某次任务 | 提交时需要，后端还会校验会员 |
| `/zh/pricing` | 价格方案 | 不需要 |

访问 `/` 会重定向到 `/zh`。`/project` 由 `AuthGuard` 在客户端检查登录状态，未登录时显示 403。路由表在 `src/routes/config.js`。

## 技术栈

| 用途 | 依赖 |
|------|------|
| 框架 | Next.js 16（App Router、Turbopack）、React 19 |
| 组件 | Ant Design 6、@ant-design/x、@ant-design/x-markdown |
| 样式 | Tailwind CSS 4 |
| 状态 | Redux Toolkit |
| 请求 | Axios、@microsoft/fetch-event-source |
| 动效 | Framer Motion、Three.js、OGL |

## 目录结构

```text
crispix-agent-frontend/
├── public/
├── src/
│   ├── app/                     # App Router
│   │   ├── layout.js            # 根布局：Redux、Ant Design 主题
│   │   ├── zh/                  # 带导航栏的页面
│   │   │   ├── page.js          # 首页
│   │   │   ├── agent/           # 智能体入口
│   │   │   ├── tool/            # 工具箱与 [toolId] 工具页
│   │   │   └── pricing/         # 价格方案
│   │   └── project/             # 智能体对话页
│   ├── components/              # agent、tool、home、layout、auth、pricing 等
│   ├── api/                     # 后端接口：auth、app、tool、upload、admin
│   ├── config/toolsConfig.js    # 13 个工具的表单与提交配置
│   ├── store/                   # Redux：auth、project
│   ├── routes/                  # 路由表与重定向逻辑
│   ├── utils/                   # request、querySSE、token、chat、history
│   └── proxy.js                 # Next.js 16 Proxy 入口（原 middleware.js）
├── next.config.mjs              # output: "standalone"
└── package.json
```

`@/` 指向 `src/`，见 `jsconfig.json`。

## 环境要求

- Node.js 20.9+（Next.js 16 的最低要求）
- npm
- 已启动的[后端](../crispix-agent-backend/README.md)，默认 `http://localhost:8080`

## 快速开始

```bash
npm install
npm run dev
```

打开 http://localhost:3000 ，会自动跳到 `/zh`。

生产构建：

```bash
npm run build
npm run start
```

`next.config.mjs` 开启了 `output: "standalone"`，部署时可以只带独立产物：

```bash
cp -r public .next/standalone/
cp -r .next/static .next/standalone/.next/
node .next/standalone/server.js
```

## 配置

### 环境变量

把 `.env.example` 复制为 `.env.local`。`.env.local` 不会被提交：

```env
NEXT_SERVER_ACTIONS_ENCRYPTION_KEY=<32 字节随机值的 base64>
```

生成方式：

```bash
node -e "console.log(require('crypto').randomBytes(32).toString('base64'))"
```

这个值固定了 Server Action 的加密密钥。多次构建或多实例部署时保持一致，可以避免 `Failed to find Server Action`。

### 后端地址

后端地址写在源码里，不读环境变量：

| 文件 | 用途 |
|------|------|
| `src/utils/request.js` | Axios 的 `baseURL`，以及刷新 Token 的地址 |
| `src/utils/querySSE.js` | 智能体的 SSE 地址 |

两个文件里的 `DEV_BASE_URL` 默认是 `http://localhost:8080`，切换环境时两处一起改。文件里的 `PROD_BASE_URL` 目前没有被引用。

## 与后端的交互

### 普通请求

`src/utils/request.js` 封装了 Axios：

- 请求自动带上 `Authorization: Bearer <accessToken>`。Token 存在 `localStorage` 的 `crispix_access_token` 和 `crispix_refresh_token`。
- 响应里 `code !== 0` 视为业务错误，统一弹出提示。
- 返回 401 时，用 Refresh Token 调 `/auth/token/refresh`。刷新期间的其他请求排队，成功后一起重试。刷新失败会清除 Token，并派发 `auth:expired` 事件，由导航栏弹出登录框。

### 智能体

1. `/zh/agent` 提交后调用 `POST /app/gen` 创建项目，在新标签页打开 `/project?projectId=<appId>`。
2. 对话页用 `GET /app/detail` 恢复历史消息。项目还没开始（`initStatus` 为 `NOT_STARTED`）时，自动发出第一条消息。
3. 每次发送都由 `querySSE` 以 POST 连接 `/web/api/v1/gpt/queryAgentStreamIncr`。事件经 `utils/chat.js` 合并后更新消息流和右侧工作区，`context_usage` 事件用来显示上下文用量。
4. `querySSE` 返回 `abort()`，用于中断当前的流。

输入框里的「规划模式」对应请求参数 `deepThink`：关闭为 `0`，后端走 ReAct；打开为 `1`，后端走 Plan-Solve。

### 图像工具

1. 工具页按 `TOOLS_CONFIG` 渲染表单。图片字段先上传到 `POST /upload/image`，换成 `fileId`。
2. 提交时调用该工具的 `executeApi`，即 `POST /tool/<name>`。拿到 `taskId` 后，地址变为 `?id=<taskId>`。
3. 每 5 秒查一次 `GET /tool/status/{taskId}`，最多 36 次（约 3 分钟）。`success` 展示结果，`failed` 展示错误。

## 图像工具

工具页地址是 `/zh/tool/<toolId>`。

| 分类 | 工具（`toolId`） |
|------|------------------|
| 图像处理 | 图像超分 `image-upscale`、超清增强 `seedvr2`、图像分层 `image-layered`、电商产品精修 `product-refinement`、超清实感 `super-resolution` |
| 风格转换 | 角色设定图 `character-setting-sheet`、人物转手办 `character-to-figurine` |
| 创意生成 | 漂浮岛立体模型 `floating-island-3d-model`、圣诞装饰品 3D 人物 `christmas-ornament-3d-character`、一键生成表情包 `emoji-sticker` |
| 电商工具 | 电商宣传海报 `ecommerce-promotion-poster`、商品详情图 `product-detail-image`、电商场景图 `ecommerce-scene-image` |

### 新增一个工具

1. 在 `src/api/tool.js` 加提交函数，调用 `POST /tool/<name>`，返回值里要有 `taskId`。
2. 在 `src/config/toolsConfig.js` 的 `TOOLS_CONFIG` 加一项，至少包含 `id`、`title`、`formConfig`、`executeApi`、`buildSubmitParams`。`id` 就是路由里的 `toolId`。
3. 在 `src/app/zh/tool/page.js` 的 `toolsData` 加一张卡片，`name` 与 `id` 相同。只有在 `TOOLS_CONFIG` 里有配置的卡片才能点击。

`formConfig` 支持的字段类型：`single_file`、`multi_file`、`text`、`textarea`、`number`、`select`、`Checkbox`、`slider`。

## 相关文档

- [仓库说明](../README.md)
- [后端](../crispix-agent-backend/README.md)
- [智能体产品文档](../作品集/Crispix-Agent智能体产品文档.md)

上游 [JoyAgent-JDGenie](https://github.com/jd-opensource/joyagent-jdgenie) 使用 Apache-2.0。本仓库的改动按 [MIT](https://opensource.org/licenses/MIT) 发布。
