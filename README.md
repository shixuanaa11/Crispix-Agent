<div align="center">

<img src="crispix-agent-frontend/public/favicon.svg" width="72" height="72" alt="Crispix">

# Crispix Agent

**面向图像创作与电商视觉的多智能体全栈开源项目（基于 [JoyAgent-JDGenie](https://github.com/jd-opensource/joyagent-jdgenie) 二次开发）**

简体中文 | [English](README_EN.md)

[![Java](https://img.shields.io/badge/Java-17-orange)](https://www.oracle.com/java/)
[![Spring Boot](https://img.shields.io/badge/Spring%20Boot-3.2.2-6DB33F)](https://spring.io/projects/spring-boot)
[![Next.js](https://img.shields.io/badge/Next.js-16-black)](https://nextjs.org/)
[![React](https://img.shields.io/badge/React-19-149ECA)](https://react.dev/)
[![Python](https://img.shields.io/badge/Python-3.11+-3776AB)](https://www.python.org/)
[![FastAPI](https://img.shields.io/badge/FastAPI-0.115+-009688)](https://fastapi.tiangolo.com/)

</div>

---

> [!NOTE]
> **项目状态说明（Final 归档版）**：本项目为个人阶段性的多智能体全栈探索与工程参考作品，前后端流式交互采用自研 SSE 事件协议与 Ant Design X 实现。目前作为**最终开源演示归档版**开放，已内置**一键免登录 Demo 模式**，方便本地零门槛运行体验；后续新项目将采用 Vercel AI SDK / A2UI 等新一代标准化前后端 Agent 交互协议。

Crispix Agent 基于京东开源智能体 [JoyAgent-JDGenie](https://github.com/jd-opensource/joyagent-jdgenie) 深度二次开发，面向图像创作、小红书图文与电商视觉工作流。在多智能体调度之上，补齐了上下文压缩、跨会话记忆、动态 Skill 体系、13 个独立图像工具页以及搜索与沙箱网关。

## 核心工程亮点

- **双模式多智能体调度 + 子任务防越权隔离**：支持 **ReAct**（单步快速响应）与 **Plan-Solve**（≤5 步自动任务拆解、步骤存档与并发执行）双模式切换；内置 `SubTaskGuard` 按当前子任务动态收窄工具权限（如纯视觉拆解/提示词优化步骤自动屏蔽生图工具），避免子任务过度执行。
- **Human-in-the-Loop 结构化交互确认**：内置 `ask_user_question` 工具与前端 **Ant Design 交互式确认卡片**（支持单选、多选与自定义补充），命中提问后优雅暂停并存档上下文，用户点选提交后自动续跑下一轮。
- **两级上下文窗口管理**：内置双层 Token 计量，支持 **Observation Masking（旧工具结果折叠）** 与 **75% 阈值自动摘要压缩**，避免长对话爆窗。
- **Redis L1 + MySQL L2 跨会话记忆**：支持用户偏好提取与三档（`full / partial / forced`）记忆注入，兼顾检索延迟与持久化。
- **运行时可插拔 Skill 体系**：支持 `skills/general` 与 `skills/selectable`（按需覆盖）两层结构，已内置 `baoyu-xhs-images`（小红书图文卡片）、`brand-visual-keeper`（品牌视觉一致性）、`competitor-snapshot`（竞品主图视觉拆解）等业务 Skill。
- **多生图引擎与异步轮询保障**：集成 `SeedDream 4.5`、`GPT-Image-2`、`NanoBanana 2` 等生图/编辑模型，WaveSpeed 接口全程采用异步提交 + 轮询机制（彻底规避 110 秒同步超时）；LLM 层兼容所有 OpenAI 协议接口（支持 `DeepSeek`、`豆包`、`Qwen` 等一键切换）。
- **开源版 / 商业版一键切换 + 零云依赖启动**：完整保留商业版手机号/短信登录、JWT、会员与腾讯云 COS；开源模板默认启用 `crispix.auth.mode=opensource`（免登录）与 `crispix.storage.mode=local`（本地磁盘图片存储），无需购买任何云服务即可本地跑通对话与文生图。

## 视频演示

三段实录演示视频均已保存在 [docs/assets](docs/assets) 目录下：

| 演示场景 | 说明 | 视频文件 |
| :--- | :--- | :--- |
| **Plan-Solve 多步规划** | 双图参考（爆款主图 + 白底产品图）→ 视觉拆解 → 提示词融合优化 → 替换生成商业主图 | [▶ 观看 `plan.mp4`](docs/assets/plan.mp4) |
| **ReAct 智能体对话** | 自然语言对话调度、Skill 加载、Human-in-the-Loop 交互确认与快速出图 | [▶ 观看 `react.mp4`](docs/assets/react.mp4) |
| **独立图像工具箱** | 13 个高频表单式图像工具（超分、精修、电商详情图/海报/场景图等）一键出图 | [▶ 观看 `tool.mp4`](docs/assets/tool.mp4) |

<details>
<summary>点击展开本地预览播放器（本地 Markdown / 支持 HTML5 video 的环境可直接播放）</summary>

#### 1. Plan-Solve 多步规划演示
<video src="docs/assets/plan.mp4" controls width="100%"></video>

#### 2. ReAct 智能体对话演示
<video src="docs/assets/react.mp4" controls width="100%"></video>

#### 3. 独立图像工具箱演示
<video src="docs/assets/tool.mp4" controls width="100%"></video>

</details>

## 界面预览

截图位于 [docs/assets](docs/assets)。

<table>
  <tr>
    <td width="50%">
      <img src="docs/assets/home.png" alt="首页：自主规划，智能创作" />
      <br /><sub>首页</sub>
    </td>
    <td width="50%">
      <img src="docs/assets/react-plan.png" alt="ReAct 与 Plan 双模式" />
      <br /><sub>ReAct 与 Plan</sub>
    </td>
  </tr>
  <tr>
    <td width="50%">
      <img src="docs/assets/agent-chat.png" alt="智能体对话入口" />
      <br /><sub>智能体对话</sub>
    </td>
    <td width="50%">
      <img src="docs/assets/chat-edit.png" alt="智能体把产品图改成动漫风格" />
      <br /><sub>对话改图</sub>
    </td>
  </tr>
  <tr>
    <td width="50%">
      <img src="docs/assets/toolbox.png" alt="工具箱列表" />
      <br /><sub>工具箱</sub>
    </td>
    <td width="50%">
      <img src="docs/assets/upscale-tool.png" alt="超清增强工具页" />
      <br /><sub>超清增强</sub>
    </td>
  </tr>
  <tr>
    <td width="50%">
      <img src="docs/assets/ecommerce-detail.png" alt="商品详情图生成结果" />
      <br /><sub>商品详情图</sub>
    </td>
    <td width="50%">
      <img src="docs/assets/tool-history.png" alt="工具使用记录" />
      <br /><sub>使用记录</sub>
    </td>
  </tr>
</table>

## 功能概览

项目采用「对话式智能体」与「表单式独立工具」双链路设计：

### 1. 智能体（`/zh/agent`）
- 入口：`/zh/agent`，后端 `POST /AutoAgent` / `/web/api/v1/gpt/queryAgentStreamIncr`（SSE 流式接口，默认 10 分钟长任务超时）
- **ReAct**（单步任务）与 **Plan-Solve**（多步规划 + 子任务工具隔离 + 并发执行 + 总结）
- 跨会话记忆、上下文窗口计量与自动压缩
- 可插拔业务 Skill（`baoyu-xhs-images` 小红书图文、`brand-visual-keeper` 品牌视觉保持、`competitor-snapshot` 竞品快照）
- 当前默认注册的精简核心工具集：图像生成与编辑（`SeedDream 4.5` / `GPT-Image-2` / `NanoBanana 2`）、视觉理解（`image_ocr_tool`）、提示词调优（`prompt_opt_tool`）、Skill 读取（`skill_read_tool`）、结构化确认提问（`ask_user_question`）

### 2. 独立图像工具箱（`/zh/tool/[toolId]`）

| 类别 | 工具 |
|------|------|
| 图像处理 | 图像超分、超清增强、超清实感、图像分层、电商产品精修 |
| 风格转换 | 角色设定图、人物转手办 |
| 创意生成 | 漂浮岛立体模型、圣诞装饰品 3D 人物、一键表情包 |
| 电商视觉 | 宣传海报、商品详情图、场景图 |

### 3. 搜索与沙箱网关（`crispix-tool`）
- 基于 FastAPI 的独立工具网关，集成 Tavily、Firecrawl、百炼/火山搜索与 E2B/AGS 沙箱执行

## 架构

```mermaid
flowchart LR
  Web["Next.js 前端 (:3000)"]
  API["Spring Boot 后端 (:8080)"]
  Tool["crispix-tool 网关 (:8000)"]
  LLM["大模型 API"]
  Img["图像模型 API"]
  Search["搜索 / 抓取 / 沙箱"]

  Web -->|"SSE 流式对话"| API
  Web -->|"REST /tool/*"| API
  API --> LLM
  API --> Img
  API --> Tool
  Tool --> Search
```

| 服务 | 技术栈 | 默认地址 |
|------|--------|----------|
| 前端 | Next.js 16、React 19、Ant Design 6、Tailwind CSS 4 | http://localhost:3000 |
| 后端 | Java 17、Spring Boot 3.2.2、MyBatis-Flex、MySQL、Redis | http://localhost:8080 |
| 工具网关 | Python 3.11、FastAPI | http://localhost:8000 |

## 环境要求

| 组件 | 版本 |
|------|------|
| JDK | 17+ |
| Maven | 3.8+ |
| Node.js | 20.9+ |
| Python | 3.11+（仅工具网关，可选） |
| MySQL | 8+ |
| Redis | 6+ |

## 快速开始（支持免登录 Demo 模式）

### 1. 一键启动基础依赖（MySQL + Redis）
项目根目录提供 `docker-compose.yml`，会自动初始化全量表结构（`crispix-agent-backend/sql/schema.sql`）：

```bash
docker compose up -d
# 如需启用 pgvector 长期向量记忆，可执行：
# docker compose --profile pgvector up -d
```

> 若使用本地已有 MySQL，手动建库 `crispix_agent` 并执行唯一全量建表脚本 `crispix-agent-backend/sql/schema.sql` 即可。

### 2. 启动后端
从精简模板复制配置文件并填入你的大模型 API Key（静态 Prompt 已拆分至 `application-prompts.yml` 自动导入，无需修改）：

```bash
cd crispix-agent-backend
cp src/main/resources/application.yml.example src/main/resources/application.yml
```

> [!TIP]
> - 默认模板已启用 `crispix.auth.mode: opensource`（免短信、免登录）和 `crispix.storage.mode: local`（本地磁盘图片存储，无需腾讯云 COS），所有配置项均支持通过环境变量注入，可开箱体验**对话与纯文生图**。
> - 如需体验**图生图 / 双图参考替换 / 视觉理解**，由于 Replicate / WaveSpeed 云端需要公网拉取参考图，请将 `crispix.storage.mode` 切为 `cos`（填入腾讯云 COS 配置），或将 `CRISPIX_PUBLIC_BASE_URL` 配置为公网可访问地址（如 ngrok / Cloudflare Tunnel）。
> - 默认 Agent 核心工具集不依赖 `crispix-tool`，仅需启动 **MySQL + Redis + 后端 + 前端** 即可跑通完整图像智能体链路。

```bash
mvn clean package -DskipTests
java -jar target/crispix-agent-backend-0.0.1-SNAPSHOT.jar
```

服务启动在 http://localhost:8080 ，接口文档地址：http://localhost:8080/doc.html 。

### 3. 启动前端

```bash
cd crispix-agent-frontend
cp .env.example .env.local
npm install
npm run dev
```

`.env.example` 已默认配置：
- `NEXT_PUBLIC_API_BASE_URL=http://localhost:8080`
- `NEXT_PUBLIC_AUTH_MODE=opensource`（开源版免登录模式；商业版请设为 `commercial`）

打开 http://localhost:3000 即可使用。

### 4. 启动工具网关（可选，仅搜索/抓取/沙箱需要）

```bash
cd crispix-tool
python -m venv .venv
# Windows: .venv\Scripts\activate
# macOS/Linux: source .venv/bin/activate
pip install -e ".[dev]"
cp .env.example .env
uvicorn src.main:app --reload --port 8000
```

OpenAPI 文档：http://localhost:8000/docs 。

## 仓库结构与文档

```text
Crispix-Agent/
├── crispix-agent-frontend/    # Next.js 前端
├── crispix-agent-backend/     # Spring Boot 后端与多智能体引擎
│   ├── skills/                # Skill 定义（SKILL.md）
│   └── sql/                   # 统一数据库脚本（schema.sql + migrations/）
├── crispix-tool/              # FastAPI 搜索、抓取与沙箱网关
├── docs/                      # 统一产品/架构文档与截图资源（assets/）
├── docker-compose.yml         # 一键拉起 MySQL + Redis（+ 可选 pgvector）
├── README.md
└── README_EN.md
```

深入阅读：
- [智能体产品文档](docs/agent-architecture.md) — 多智能体架构、上下文压缩、记忆与 Skill 机制
- [上下文系统详解](docs/context-system.md) — Token 计量与两级压缩设计
- [项目立项与产品规划](docs/product-plan.md) — 产品背景与边界
- [智能体产品评估报告](docs/product-evaluation.md) — 产品与市场复盘

## 许可证

本项目按 [MIT](https://opensource.org/licenses/MIT) 许可证发布。
