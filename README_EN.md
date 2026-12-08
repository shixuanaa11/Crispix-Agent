<div align="center">

<img src="crispix-agent-frontend/public/favicon.svg" width="72" height="72" alt="Crispix">

# Crispix Agent

**An Open-Source Full-Stack Multi-Agent Platform for AI Visual Creation & E-Commerce Workflows**

[简体中文](README.md) | English

[![Java](https://img.shields.io/badge/Java-17-orange)](https://www.oracle.com/java/)
[![Spring Boot](https://img.shields.io/badge/Spring%20Boot-3.2.2-6DB33F)](https://spring.io/projects/spring-boot)
[![Next.js](https://img.shields.io/badge/Next.js-16-black)](https://nextjs.org/)
[![React](https://img.shields.io/badge/React-19-149ECA)](https://react.dev/)
[![Python](https://img.shields.io/badge/Python-3.11+-3776AB)](https://www.python.org/)
[![FastAPI](https://img.shields.io/badge/FastAPI-0.115+-009688)](https://fastapi.tiangolo.com/)

</div>

---

> [!NOTE]
> **Project Status (Final Archive / Reference Release)**: Built on top of [JoyAgent-JDGenie](https://github.com/jd-opensource/joyagent-jdgenie), this repository is open-sourced as a personal full-stack multi-agent engineering exploration and reference archive using a custom SSE streaming protocol and Ant Design X, with a built-in **zero-login Demo Mode**. Newer agent projects are recommended to adopt standardized protocols such as Vercel AI SDK UI Streams or A2UI / AG-UI.

## Key Engineering Highlights

- **Dual-Mode Multi-Agent Orchestration + Sub-Task Guard**: Seamlessly switches between **ReAct** (single-step fast execution) and **Plan-Solve** (up to 5-step task decomposition, plan checkpointing, and concurrent sub-task execution) over real-time SSE streaming. Built-in `SubTaskGuard` dynamically scopes available tools per sub-task (blocking image-generation tools during pure visual-analysis or prompt-tuning steps) to prevent over-execution.
- **Human-in-the-Loop Interactive Confirmation**: Built-in `ask_user_question` tool paired with an **Ant Design interactive selection card** (single-select, multi-select, and custom notes). Calling it gracefully pauses and checkpoints the turn, then automatically resumes on the next turn once the user confirms.
- **Two-Stage Context Window Management**: Dual-layer token accounting with **Observation Masking** (folding older tool outputs) and **75% threshold automatic context compression** to keep long visual sessions stable.
- **Redis L1 + MySQL L2 Cross-Session Memory**: Extracts and persists user preferences with three-tier injection (`full / partial / forced`) for low-latency personalized workflows.
- **Runtime Pluggable Skill System**: Two-layer architecture (`skills/general` + `skills/selectable`) with built-in domain skills including `baoyu-xhs-images` (social content carousels), `brand-visual-keeper` (brand consistency), and `competitor-snapshot` (competitor visual breakdown).
- **Multi-Engine Async Image Pipeline**: Supports `SeedDream 4.5`, `GPT-Image-2`, and `NanoBanana 2` with full async submit-and-poll handling on WaveSpeed (eliminating 110s sync timeouts), plus OpenAI-compatible LLM routing (`DeepSeek`, `Doubao`, `Qwen`, etc.).
- **Zero-Cloud & Zero-Login Open-Source Defaults**: Retains full commercial phone/SMS + JWT + membership + Tencent COS support, while defaulting to `crispix.auth.mode=opensource` (zero-login) and `crispix.storage.mode=local` (local disk image storage) in `application.yml.example` so anyone can run chat and text-to-image locally without cloud accounts.

## Video Demos

Three recorded walkthroughs are available in [docs/assets](docs/assets):

| Demo | Highlights | Video |
| :--- | :--- | :--- |
| **Plan-Solve Multi-Step** | Dual-image reference (hero ad + white-bg product) → visual breakdown → prompt fusion → commercial product replacement | [▶ Watch `plan.mp4`](docs/assets/plan.mp4) |
| **ReAct Agent Chat** | Natural-language tool orchestration, Skill loading, Human-in-the-Loop confirmation card & fast generation | [▶ Watch `react.mp4`](docs/assets/react.mp4) |
| **Standalone Image Toolbox** | 13 form-driven visual tools (upscale, retouching, e-commerce posters, detail visuals & lifestyle scenes) | [▶ Watch `tool.mp4`](docs/assets/tool.mp4) |

<details>
<summary>Expand local HTML5 video players</summary>

#### 1. Plan-Solve Multi-Step Demo
<video src="docs/assets/plan.mp4" controls width="100%"></video>

#### 2. ReAct Agent Chat Demo
<video src="docs/assets/react.mp4" controls width="100%"></video>

#### 3. Standalone Image Toolbox Demo
<video src="docs/assets/tool.mp4" controls width="100%"></video>

</details>

## Architecture

```mermaid
flowchart LR
  Web["Next.js Frontend (:3000)"]
  API["Spring Boot Backend (:8080)"]
  Tool["crispix-tool Gateway (:8000)"]
  LLM["LLM APIs"]
  Img["Image Model APIs"]
  Search["Search / Scrape / Sandbox"]

  Web -->|"SSE Streaming"| API
  Web -->|"REST /tool/*"| API
  API --> LLM
  API --> Img
  API --> Tool
  Tool --> Search
```

| Service | Tech Stack | Default URL |
|---------|-----------|-------------|
| Frontend | Next.js 16, React 19, Ant Design 6, Tailwind CSS 4 | http://localhost:3000 |
| Backend | Java 17, Spring Boot 3.2.2, MyBatis-Flex, MySQL, Redis | http://localhost:8080 |
| Tool Gateway | Python 3.11, FastAPI (Tavily, Firecrawl, E2B/AGS) | http://localhost:8000 |

## Features

1. **Conversational Visual Agent (`/zh/agent`)**: ReAct & Plan-Solve planning (10-minute SSE timeout + `SubTaskGuard`), focused visual core tools (`SeedDream 4.5`, `GPT-Image-2`, `NanoBanana 2`, `image_ocr_tool`, `prompt_opt_tool`, `skill_read_tool`, `ask_user_question`), cross-session memory, and dynamic Skill loading.
2. **13 Standalone Image Tools (`/zh/tool/[toolId]`)**:
   - **Enhancement**: Super-resolution, HD Enhancement, Photorealism, Layering, E-Commerce Product Retouching
   - **Style & Creative**: Character Sheet, Figurine Conversion, Floating Island 3D, Sticker Pack
   - **E-Commerce**: Promo Poster, Product Detail Visuals, Lifestyle Scene Generation
3. **Search & Sandbox Gateway (`crispix-tool`)**: Optional FastAPI microservice powering web search, scraping, and sandbox execution.

## Quick Start (Zero-Login Demo Mode)

### Prerequisites
- JDK 17+, Maven 3.8+, Node.js 20.9+, MySQL 8+, Redis 6+ (Python 3.11+ optional for `crispix-tool`)

### 1. Start Dependencies (MySQL + Redis)
Use the root `docker-compose.yml` to start MySQL 8 and Redis 7 (automatically imports `crispix-agent-backend/sql/schema.sql`):
```bash
docker compose up -d
# Optional: include pgvector for long-term vector memory
# docker compose --profile pgvector up -d
```
> If using an existing MySQL instance, create `crispix_agent` and run `crispix-agent-backend/sql/schema.sql`.

### 2. Backend
```bash
cd crispix-agent-backend
cp src/main/resources/application.yml.example src/main/resources/application.yml
# Fill in your LLM_API_KEY (static prompts are imported automatically from application-prompts.yml)
# Defaults: crispix.auth.mode=opensource (zero-login) & crispix.storage.mode=local (no Tencent COS needed)
mvn clean package -DskipTests
java -jar target/crispix-agent-backend-0.0.1-SNAPSHOT.jar
```

> [!TIP]
> - `crispix.storage.mode: local` works out-of-the-box for chat and text-to-image without any cloud storage, and the default visual agent toolset does not require `crispix-tool`.
> - For **image-to-image / dual-image reference replacement**, Replicate and WaveSpeed require publicly accessible image URLs: switch `crispix.storage.mode` to `cos`, or expose `CRISPIX_PUBLIC_BASE_URL` via a public tunnel (e.g., ngrok / Cloudflare Tunnel).

### 3. Frontend
```bash
cd crispix-agent-frontend
cp .env.example .env.local
npm install
npm run dev
```
Open http://localhost:3000 — with `NEXT_PUBLIC_AUTH_MODE=opensource`, you can jump straight into `/zh/agent` and `/zh/tool/*` without logging in.

### 4. Tool Gateway (Optional)
```bash
cd crispix-tool
python -m venv .venv
source .venv/bin/activate  # Windows: .venv\Scripts\activate
pip install -e ".[dev]"
cp .env.example .env
uvicorn src.main:app --reload --port 8000
```

## License

Released under the [MIT License](https://opensource.org/licenses/MIT).
