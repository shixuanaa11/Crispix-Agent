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
> **Project Status (v1.0 Maintenance / Reference Release)**: Built on top of [JoyAgent-JDGenie](https://github.com/jd-opensource/joyagent-jdgenie), this project uses a custom SSE streaming protocol and Ant Design X on the frontend. It is open-sourced as a complete full-stack multi-agent engineering reference with a built-in **zero-login Demo Mode**. Newer agent projects are recommended to adopt standardized protocols such as Vercel AI SDK UI Streams or A2UI / AG-UI.

## Key Engineering Highlights

- **Dual-Mode Multi-Agent Orchestration**: Seamlessly switches between **ReAct** (single-step fast execution) and **Plan-Solve** (up to 5-step task decomposition with concurrent sub-task execution) over real-time SSE streaming.
- **Two-Stage Context Window Management**: Dual-layer token accounting with **Observation Masking** (folding older tool outputs) and **75% threshold automatic context compression** to keep long visual sessions stable.
- **Redis L1 + MySQL L2 Cross-Session Memory**: Extracts and persists user preferences with three-tier injection (`full / partial / forced`) for low-latency personalized workflows.
- **Runtime Pluggable Skill System**: Two-layer architecture (`skills/general` + `skills/selectable`) with built-in domain skills including `baoyu-xhs-images` (social content carousels), `brand-visual-keeper` (brand consistency), and `competitor-snapshot` (competitor visual breakdown).
- **Zero-Cloud & Zero-Login Open-Source Defaults**: Retains full commercial phone/SMS + JWT + membership + Tencent COS support, while defaulting to `crispix.auth.mode=opensource` (zero-login) and `crispix.storage.mode=local` (local disk image storage) in `application.yml.example` so anyone can run locally without cloud accounts.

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

1. **Conversational Visual Agent (`/zh/agent`)**: ReAct & Plan-Solve planning, multimodal image understanding/generation, prompt optimization, cross-session memory, and dynamic Skill loading.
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
