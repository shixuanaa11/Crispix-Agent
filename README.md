<div align="center">

<img src="crispix-agent-frontend/public/favicon.svg" width="72" height="72" alt="Crispix">

# Crispix Agent

**基于 [JoyAgent-JDGenie](https://github.com/jd-opensource/joyagent-jdgenie) 二次开发的图像开源智能体。**

[![Java](https://img.shields.io/badge/Java-17-orange)](https://www.oracle.com/java/)
[![Spring Boot](https://img.shields.io/badge/Spring%20Boot-3.2.2-6DB33F)](https://spring.io/projects/spring-boot)
[![Next.js](https://img.shields.io/badge/Next.js-16-black)](https://nextjs.org/)
[![React](https://img.shields.io/badge/React-19-149ECA)](https://react.dev/)
[![Python](https://img.shields.io/badge/Python-3.11+-3776AB)](https://www.python.org/)
[![FastAPI](https://img.shields.io/badge/FastAPI-0.115+-009688)](https://fastapi.tiangolo.com/)

</div>

---

Crispix Agent 基于京东开源智能体 [JoyAgent-JDGenie](https://github.com/jd-opensource/joyagent-jdgenie) 二次开发，面向图像创作。在原有多智能体调度之上，补上图像生成与编辑、独立工具页，以及搜索和沙箱网关。

「说一句话完成图像任务」和「打开一个工具页直接出图」是两条独立链路。

- **智能体**：自然语言对话。ReAct 处理单步任务，Plan-Solve 拆解多步任务，通过 SSE 流式返回思考、工具状态和结果。
- **图像工具**：13 个独立工具页。上传图片、填写参数、提交任务、轮询结果。这些工具不由智能体调度。
- **工具网关**：`crispix-tool` 为后端提供搜索、网页抓取和沙箱执行。

## 目录

- [界面](#界面)
- [功能](#功能)
- [架构](#架构)
- [仓库结构](#仓库结构)
- [环境要求](#环境要求)
- [快速开始](#快速开始)
- [配置](#配置)
- [文档](#文档)
- [参与贡献](#参与贡献)
- [许可证](#许可证)

## 界面

截图来自 [作品集/作品集图片](作品集/作品集图片)。

<table>
  <tr>
    <td width="50%">
      <img src="作品集/作品集图片/屏幕截图%202026-11-22%20121830.png" alt="首页：自主规划，智能创作" />
      <br /><sub>首页</sub>
    </td>
    <td width="50%">
      <img src="作品集/作品集图片/屏幕截图%202026-03-21%20191735.png" alt="ReAct 与 Plan 双模式" />
      <br /><sub>ReAct 与 Plan</sub>
    </td>
  </tr>
  <tr>
    <td width="50%">
      <img src="作品集/作品集图片/屏幕截图%202026-11-22%20121853.png" alt="智能体对话入口" />
      <br /><sub>智能体对话</sub>
    </td>
    <td width="50%">
      <img src="作品集/作品集图片/屏幕截图%202026-01-24%20175741.png" alt="智能体把产品图改成动漫风格" />
      <br /><sub>对话改图</sub>
    </td>
  </tr>
  <tr>
    <td width="50%">
      <img src="作品集/作品集图片/屏幕截图%202026-03-03%20033126.png" alt="工具箱列表" />
      <br /><sub>工具箱</sub>
    </td>
    <td width="50%">
      <img src="作品集/作品集图片/屏幕截图%202026-03-03%20032818.png" alt="超清增强工具页" />
      <br /><sub>超清增强</sub>
    </td>
  </tr>
  <tr>
    <td width="50%">
      <img src="作品集/作品集图片/屏幕截图%202026-03-03%20032715.png" alt="商品详情图生成结果" />
      <br /><sub>商品详情图</sub>
    </td>
    <td width="50%">
      <img src="作品集/作品集图片/屏幕截图%202026-03-21%20191625.png" alt="工具使用记录" />
      <br /><sub>使用记录</sub>
    </td>
  </tr>
</table>

## 功能

### 智能体

入口：`/zh/agent`，后端 `POST /AutoAgent`（SSE）。

- ReAct：思考 → 调用工具 → 观察结果，适合单步对话
- Plan-Solve：规划不超过 5 步的子任务，再逐步执行并总结
- 跨会话记忆、上下文窗口计量与压缩
- 可插拔 Skill：`skills/general` 默认启用，`skills/selectable` 按需覆盖
- 智能体自行调度的工具包括图像生成与编辑、视觉理解、提示词优化、Skill 读取和会话文件清单

### 图像工具

入口：`/zh/tool/[toolId]`，后端 `POST /tool/*`。

| 类别 | 工具 |
|------|------|
| 图像处理 | 图像超分、超清增强、超清实感、图像分层、电商产品精修 |
| 风格转换 | 角色设定图、人物转手办 |
| 创意生成 | 漂浮岛立体模型、圣诞装饰品 3D 人物、一键表情包 |
| 电商 | 宣传海报、商品详情图、场景图 |

### 平台

- 手机号登录、短信验证码、Access Token + Refresh Token
- 会话与项目、文件上传（对象存储）
- 会员与定价页

## 架构

```mermaid
flowchart LR
  Web["Next.js 前端"]
  API["Spring Boot :8080"]
  Tool["crispix-tool :8000"]
  LLM["大模型"]
  Img["图像模型"]
  Search["搜索 / 抓取 / 沙箱"]

  Web -->|"SSE /AutoAgent"| API
  Web -->|"REST /tool/*"| API
  API --> LLM
  API --> Img
  API --> Tool
  Tool --> Search
```

| 服务 | 技术 | 默认地址 |
|------|------|----------|
| 前端 | Next.js 16、React 19、Ant Design 6、Tailwind CSS 4 | http://localhost:3000 |
| 后端 | Java 17、Spring Boot 3.2.2、MyBatis-Flex、MySQL、Redis | http://localhost:8080 |
| 工具网关 | Python 3.11、FastAPI | http://localhost:8000 |

本地开发时，前端请求写死为 `http://localhost:8080`（见 `crispix-agent-frontend/src/utils/request.js`）。智能体不依赖工具网关也能对话；搜索和沙箱能力需要先启动 `crispix-tool`。

## 仓库结构

```text
Crispix-Agent/
├── crispix-agent-frontend/    # Next.js 前端
├── crispix-agent-backend/     # Spring Boot 后端与智能体
│   ├── skills/                # Skill 定义（SKILL.md）
│   └── sql/                   # 数据库脚本
├── crispix-tool/              # FastAPI 搜索、抓取与沙箱网关
└── README.md
```

各子项目有自己的说明：

- [前端](crispix-agent-frontend/README.md)
- [后端](crispix-agent-backend/README.md)
- [工具网关](crispix-tool/README.md)
- [Skill 目录约定](crispix-agent-backend/skills/README.md)

## 环境要求

| 组件 | 版本 |
|------|------|
| JDK | 17+ |
| Maven | 3.8+ |
| Node.js | 20.9+ |
| Python | 3.11+（仅工具网关） |
| MySQL | 8+ |
| Redis | 6+ |

## 快速开始

三个服务分开启动。先准备数据库，再启动后端，最后启动前端。

### 1. 数据库

在 MySQL 中创建库，并执行 `crispix-agent-backend/sql/` 下的建表脚本。

### 2. 后端

编辑 `crispix-agent-backend/src/main/resources/application.yml`，填入数据库、Redis、对象存储和大模型相关配置。

```bash
cd crispix-agent-backend
mvn clean package -DskipTests
java -jar target/crispix-agent-backend-0.0.1-SNAPSHOT.jar
```

服务启动在 http://localhost:8080 。接口文档由 Knife4j / SpringDoc 提供。

### 3. 前端

```bash
cd crispix-agent-frontend
npm install
npm run dev
```

打开 http://localhost:3000 。生产构建：

```bash
npm run build
npm run start
```

### 4. 工具网关（可选）

```bash
cd crispix-tool
python -m venv .venv
```

Windows：

```bash
.venv\Scripts\activate
pip install -e ".[dev]"
copy .env.example .env
uvicorn src.main:app --reload --port 8000
```

macOS / Linux 将激活命令换成 `source .venv/bin/activate`，复制环境文件用 `cp .env.example .env`。

OpenAPI：http://localhost:8000/docs

## 配置

不要把密钥提交到仓库。

| 位置 | 作用 |
|------|------|
| `crispix-agent-backend/src/main/resources/application.yml` | 从 `application.yml.example` 复制。端口、MySQL、Redis、JWT、大模型、对象存储、短信。原文件已从 git 排除 |
| `crispix-agent-frontend/.env.local` | `NEXT_SERVER_ACTIONS_ENCRYPTION_KEY`。后端地址写在 `src/utils/request.js` 和 `src/utils/querySSE.js` |
| `crispix-tool/.env` | Tavily、Firecrawl、百炼、E2B / AGS 沙箱 |

后端需要可用的大模型密钥后，智能体对话才能跑通。图像工具还依赖对应的图像模型服务。

## 文档

仓库内的产品与设计说明：

| 文档 | 内容 |
|------|------|
| [智能体产品文档](作品集/Crispix-Agent智能体产品文档.md) | 智能体架构、记忆、Skill、SSE |
| [项目立项与产品规划](作品集/Crispix-Agent项目立项与产品规划文档.md) | 背景、用户、功能边界 |
| [智能体产品评估](作品集/Crispix-Agent智能体产品评估报告.md) | 产品与市场评估 |

## 参与贡献

1. Fork 本仓库并新建分支：`feat/...` 或 `fix/...`
2. 提交信息使用 `type(scope): subject`，例如 `feat(agent): add session file listing`
3. 后端改动配上必要的 SQL 迁移；前端改动保持现有 ESLint 规则
4. 发起 Pull Request，说明动机、主要改动和验证方式

类型：`feat`、`fix`、`docs`、`refactor`、`test`、`chore`。

## 许可证

本项目按 [MIT](https://opensource.org/licenses/MIT) 许可证发布。
