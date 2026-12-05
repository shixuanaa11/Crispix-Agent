<div align="center">

# Crispix Agent Backend

**Crispix 的后端：在 [JoyAgent-JDGenie](https://github.com/jd-opensource/joyagent-jdgenie) 上二次开发的图像智能体服务。**

[![Java](https://img.shields.io/badge/Java-17-orange)](https://www.oracle.com/java/)
[![Spring Boot](https://img.shields.io/badge/Spring%20Boot-3.2.2-6DB33F)](https://spring.io/projects/spring-boot)
[![Maven](https://img.shields.io/badge/Maven-3.8+-C71A36)](https://maven.apache.org/)

</div>

基于京东开源智能体二次开发。保留 ReAct 与 Plan-Solve 两套调度，把能力收束到图像生成、图像编辑和电商视觉，并加上独立的图像工具接口、分层记忆和文件工作区。

上游仓库：[jd-opensource/joyagent-jdgenie](https://github.com/jd-opensource/joyagent-jdgenie)。

## 目录

- [它负责什么](#它负责什么)
- [架构](#架构)
- [目录结构](#目录结构)
- [环境要求](#环境要求)
- [快速开始](#快速开始)
- [配置](#配置)
- [接口](#接口)
- [智能体](#智能体)
- [相关文档](#相关文档)

## 它负责什么

两条业务线，互不调用。

| 模块 | 入口 | 行为 |
|------|------|------|
| 智能体 | `POST /AutoAgent`（SSE） | 对话、规划、调用智能体自己的工具，流式返回思考和结果 |
| 图像工具 | `POST /tool/*` | 用户在工具页提交单次任务，异步执行后轮询状态 |

另外提供登录、上传、项目列表、邀请码和管理后台。

智能体内部工具包括图像生成与编辑、提示词优化、视觉理解、网页搜索、以图搜图、会话文件读写，以及记忆检索。搜索和沙箱文件操作会转发到 [crispix-tool](../crispix-tool/README.md)。

## 架构

```mermaid
flowchart LR
  Client["前端 / 调用方"]
  API["本服务 :8080"]
  LLM["大模型"]
  Img["图像模型"]
  Tool["crispix-tool :8000"]
  DB["MySQL / Redis"]

  Client -->|"SSE /AutoAgent"| API
  Client -->|"REST /tool/*"| API
  API --> LLM
  API --> Img
  API --> Tool
  API --> DB
```

| 模式 | 类 | 何时使用 |
|------|----|----------|
| ReAct | `ReactImplAgent` | 单步对话：思考、调用工具、观察 |
| Plan-Solve | `PlanningAgent` + `ExecutorAgent` | 多步图像任务：先规划，再按子任务执行 |
| 总结 | `SummaryAgent` | 任务结束后整理结果和产出文件 |

`deepThink == 0` 走 ReAct，否则走 Plan-Solve。入口在 `GenieController`，由 `AgentHandlerFactory` 按类型分发。

## 目录结构

```text
crispix-agent-backend/
├── src/main/java/com/jd/genie/
│   ├── GenieApplication.java
│   ├── agent/                 # 智能体、记忆、Skill、工具、提示词
│   │   ├── agent/             # BaseAgent、ReAct、Planning、Executor
│   │   ├── memory/            # 分层记忆、召回、注入、检查点
│   │   ├── skill/             # Skill 扫描与快照
│   │   └── tool/              # 智能体可调用的工具
│   ├── controller/            # HTTP / SSE
│   ├── service/               # 调度、鉴权、工具任务、持久化
│   └── data/                  # 实体与 Mapper
├── src/main/resources/application.yml.example
├── skills/                    # general/ 与 selectable/
├── sql/                       # 建表脚本
├── pom.xml
└── sql/
    ├── schema.sql
    └── migrations/
```

Skill 约定见 [skills/README.md](skills/README.md)。

## 环境要求

- JDK 17
- Maven 3.8+
- MySQL 8
- Redis 6
- 可用的大模型接口
- 需要搜索或沙箱时，再启动 `crispix-tool`（默认 `http://127.0.0.1:8000`）

## 快速开始

```bash
# 1. 建库并执行脚本
mysql -u <user> -p <database> < sql/schema.sql

# 2. 复制配置模板，再填入数据库、Redis 和大模型密钥
cp src/main/resources/application.yml.example src/main/resources/application.yml

# 3. 打包并启动
mvn clean package -DskipTests
java -jar target/crispix-agent-backend-0.0.1-SNAPSHOT.jar
```

推荐使用根目录的 `docker compose up -d` 一键启动 MySQL 与 Redis（自动初始化 `sql/schema.sql`），随后直接 `mvn clean package -DskipTests` 与 `java -jar` 启动后端。

默认地址：

- 服务：http://localhost:8080
- Knife4j：http://localhost:8080/doc.html

## 配置

密钥只放在本地的 `application.yml`。这个文件已从 git 排除，仓库里只保留 `application.yml.example`。第一次使用时复制模板再填入真实值。

| 配置 | 作用 |
|------|------|
| `server.port` | 默认 `8080` |
| `spring.datasource` | MySQL |
| `spring.data.redis` | 会话与缓存 |
| `jwt` | Access Token 24 小时，Refresh Token 7 天 |
| `llm` | 对话模型的地址、密钥、窗口大小 |
| `embedding` | 记忆向量化 |
| `cos` | 腾讯云对象存储 |
| `sms.tencent` | 短信验证码 |
| `replicate` / `waveSpeed` | 图像模型 |
| `autobots.autoagent.crispix_tool_url` | 工具网关，默认 `http://127.0.0.1:8000` |
| `autobots.autoagent.planner` / `executor` | 规划与执行的提示词、步数、模型 |

改完配置后重新打包再启动。

## 接口

### 智能体

| 方法 | 路径 | 说明 |
|------|------|------|
| `POST` | `/AutoAgent` | SSE 调度入口，带心跳 |
| `GET` | `/agent/selectable-tools` | 前端可选工具 |
| `POST` | `/web/api/v1/gpt/queryAgentStreamIncr` | 流式增量查询 |
| `GET` | `/web/health` | 健康检查 |

### 图像工具

`POST /tool/<name>` 提交任务，`GET /tool/status/{taskId}` 查状态，`GET /tool/history` 查记录。

| 路径 | 工具 |
|------|------|
| `/tool/recraft-crisp-upscale` | 图像超分 |
| `/tool/seedvr2` | 超清增强 |
| `/tool/qwen-image-layered` | 图像分层 |
| `/tool/product-refinement` | 电商产品精修 |
| `/tool/character-setting-sheet` | 角色设定图 |
| `/tool/character-to-figurine` | 人物转手办 |
| `/tool/floating-island-3d-model` | 漂浮岛立体模型 |
| `/tool/christmas-ornament-3d-character` | 圣诞装饰品 3D 人物 |
| `/tool/emoji-sticker` | 表情包 |
| `/tool/ecommerce-promotion-poster` | 电商宣传海报 |
| `/tool/product-detail-image` | 商品详情图 |
| `/tool/ecommerce-scene-image` | 电商场景图 |

### 账号与文件

| 方法 | 路径 | 说明 |
|------|------|------|
| `GET` | `/auth/captcha` | 图形验证码 |
| `POST` | `/auth/sms/send` | 短信验证码 |
| `POST` | `/auth/login/phone` | 手机号登录 |
| `POST` | `/auth/token/refresh` | 刷新 Token |
| `POST` | `/upload/image` | 上传图片 |
| `POST` | `/app/gen` | 创建项目 |
| `GET` | `/app/list` | 项目列表 |

## 智能体

主循环在 `BaseAgent.run`：写入用户消息，然后在步数上限内重复「压缩上下文 → 执行一步」。

- **上下文**：先折叠较早的工具输出，token 预算过高时再做锚点摘要。
- **记忆**：跨会话的画像、场景和召回，写入提示词里的 `user_persona`、`scene`、`recalled_memory`。
- **Skill**：启动时扫描 `skills/general` 和 `skills/selectable`。同名时后者覆盖前者。每个技能目录里要有带 `name` 和 `description` 的 `SKILL.md`。
- **产物**：图像和文件通过 SSE 事件推给前端，不在工具里直接写响应流。

## 相关文档

- [仓库说明](../README.md)
- [Skill 目录](skills/README.md)
- [智能体产品文档](../docs/agent-architecture.md)

上游 [JoyAgent-JDGenie](https://github.com/jd-opensource/joyagent-jdgenie) 使用 Apache-2.0。本仓库的改动按 [MIT](https://opensource.org/licenses/MIT) 发布。
