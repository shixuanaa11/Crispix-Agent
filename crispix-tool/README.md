# crispix-tool

多 Provider 聚合代理服务，为 Crispix Agent（Java / Spring Boot）提供统一搜索、AI 能力与沙箱执行接口。

## 架构

```
Crispix Agent (Feign) ──→ crispix-tool (FastAPI) ──→ Tavily / Firecrawl / 阿里百炼 / E2B
```

- **文本搜索**：Tavily 优先 + Firecrawl 降级，返回 title + url + snippet
- **以图搜图**：阿里云百炼 qwen 系列模型 + image_search 工具
- **文搜图**：阿里云百炼 qwen 系列模型 + web_search_image 工具
- **网页抓取**：Firecrawl → httpx 兜底
- **沙箱执行**：E2B 云端隔离 Linux 沙箱，支持 Bash 执行和文件操作
- **中间件**：RequestID 注入、异常兜底、150s 硬超时、访问日志
- **可观测性**：structlog 结构化日志 + Prometheus 指标 + OpenTelemetry 链路追踪

## 快速开始

### 环境要求

- Python 3.11+
- Windows / macOS / Linux

### 1. 克隆项目

```bash
cd crispix-tool
```

### 2. 创建虚拟环境

```bash
python -m venv .venv
```

**激活虚拟环境**：

```bash
# Windows
.venv\Scripts\activate

# macOS / Linux
source .venv/bin/activate
```

### 3. 安装依赖

```bash
pip install -e ".[dev]"
```

### 4. 配置环境变量

```bash
cp .env.example .env
```

编辑 `.env` 填入真实的 API Key：

```bash
# Tavily（必填，文本搜索主 Provider）
TAVILY_API_KEY=tvly-your-real-key

# Firecrawl（必填，文本搜索降级 + 网页抓取）
FIRECRAWL_API_KEY=fc-your-real-key

# 阿里百炼（必填，以图搜图 + 文搜图）
ALIYUN_API_KEY=your-real-key
ALIYUN_WORKSPACE_ID=llm-xxxxxxxx
ALIYUN_MODEL=qwen3.7-plus

# E2B 沙箱（可选，启用沙箱功能时必填）
E2B_API_KEY=e2b_your_real_key
SANDBOX_TEMPLATE=base
SANDBOX_TIMEOUT=300
SANDBOX_CLEANUP_AFTER=1800
```

### 5. 启动服务

```bash
uvicorn src.main:app --reload --port 8000
```

访问 http://localhost:8000/docs 查看自动生成的 OpenAPI 文档。

## API 端点

### 搜索接口

| 方法 | 路径 | 说明 |
|------|------|------|
| `POST` | `/api/v1/search/web` | 文本搜索（Tavily 主 + Firecrawl 降级） |
| `POST` | `/api/v1/search/image` | 以图搜图（图片 URL → 视觉相似图片） |
| `POST` | `/api/v1/search/text-to-image` | 文搜图（文字描述 → 互联网图片） |
| `POST` | `/api/v1/search/fetch` | 网页抓取 |

### 沙箱接口

| 方法 | 路径 | 说明 |
|------|------|------|
| `GET` | `/v1/sandbox/health` | 沙箱健康检查（含缓存会话数） |
| `POST` | `/v1/sandbox/bash/exec` | 执行 Bash 命令 |
| `POST` | `/v1/sandbox/file/read` | 读取文件 |
| `POST` | `/v1/sandbox/file/write` | 写入文件（自动创建父目录） |
| `POST` | `/v1/sandbox/file/edit` | 编辑文件（字符串替换，防多处匹配） |
| `POST` | `/v1/sandbox/file/list` | 列出目录文件 |
| `POST` | `/v1/sandbox/file/remove` | 删除文件 |
| `POST` | `/v1/sandbox/file/download-url` | 生成下载链接 |

### 系统接口

| 方法 | 路径 | 说明 |
|------|------|------|
| `GET` | `/health` | 存活检查 |
| `GET` | `/ready` | Provider 就绪检查（含沙箱） |
| `GET` | `/metrics` | Prometheus 指标 |

### 文本搜索

```bash
curl -X POST http://localhost:8000/api/v1/search/web \
  -H "Content-Type: application/json" \
  -d '{"query": "Python FastAPI 最佳实践", "max_results": 5}'
```

响应示例：

```json
{
  "results": [
    {
      "title": "FastAPI 入门教程",
      "url": "https://example.com/fastapi-guide",
      "snippet": "FastAPI 是一个现代、高性能的 Python Web 框架...",
      "source": "tavily",
      "score": 0.95
    }
  ],
  "provider_used": "tavily",
  "fallback_triggered": false,
  "latency_ms": 1234.5,
  "model_reply": ""
}
```

### 以图搜图

```bash
curl -X POST http://localhost:8000/api/v1/search/image \
  -H "Content-Type: application/json" \
  -d '{"image_url": "https://example.com/photo.jpg", "description": "找相似风格"}'
```

### 文搜图

```bash
curl -X POST http://localhost:8000/api/v1/search/text-to-image \
  -H "Content-Type: application/json" \
  -d '{"query": "适合做 PPT 封面的科技感背景图", "max_results": 5}'
```

### 网页抓取

```bash
curl -X POST http://localhost:8000/api/v1/search/fetch \
  -H "Content-Type: application/json" \
  -d '{"url": "https://example.com", "mode": "markdown"}'
```

### 沙箱 Bash 执行

```bash
curl -X POST http://localhost:8000/v1/sandbox/bash/exec \
  -H "Content-Type: application/json" \
  -d '{"session_id": "test-001", "command": "echo hello && python3 --version"}'
```

响应示例：

```json
{
  "exit_code": 0,
  "stdout": "hello\nPython 3.11.0\n",
  "stderr": ""
}
```

### 沙箱文件操作

```bash
# 写入文件
curl -X POST http://localhost:8000/v1/sandbox/file/write \
  -H "Content-Type: application/json" \
  -d '{"session_id":"test-001","file_path":"/home/user/test.txt","content":"Hello E2B"}'

# 读取文件
curl -X POST http://localhost:8000/v1/sandbox/file/read \
  -H "Content-Type: application/json" \
  -d '{"session_id":"test-001","file_path":"/home/user/test.txt"}'

# 编辑文件（字符串替换）
curl -X POST http://localhost:8000/v1/sandbox/file/edit \
  -H "Content-Type: application/json" \
  -d '{"session_id":"test-001","file_path":"/home/user/test.txt","old_string":"Hello","new_string":"Hello World"}'

# 列出目录
curl -X POST http://localhost:8000/v1/sandbox/file/list \
  -H "Content-Type: application/json" \
  -d '{"session_id":"test-001","dir_path":"/home/user","depth":1}'

# 删除文件
curl -X POST http://localhost:8000/v1/sandbox/file/remove \
  -H "Content-Type: application/json" \
  -d '{"session_id":"test-001","file_path":"/home/user/test.txt"}'

# 生成下载链接
curl -X POST http://localhost:8000/v1/sandbox/file/download-url \
  -H "Content-Type: application/json" \
  -d '{"session_id":"test-001","file_path":"/home/user/report.html"}'
```

## 沙箱架构

```
┌──────────────┐     HTTP/JSON      ┌──────────────────┐     E2B SDK      ┌──────────────────┐
│  Java Agent  │ ──────────────────> │  Sandbox Gateway  │ ──────────────> │  E2B Cloud       │
│  (OkHttp)    │ <────────────────── │  (FastAPI)        │ <────────────── │  Sandbox (Linux) │
└──────────────┘                    └──────────────────┘                 └──────────────────┘
```

**核心设计**：
- 每个 `session_id` 对应一个沙箱实例，session 级别复用
- 沙箱超时后自动暂停（pause）而非销毁（kill），保留文件系统状态
- 有新的请求时自动恢复（auto_resume）沙箱
- 超过 30 分钟无活动后自动清理沙箱

## 运行测试

```bash
pytest tests/ -v
```

## 生产部署

```bash
uvicorn src.main:app \
  --host 0.0.0.0 --port 8000 \
  --workers 2 \
  --loop uvloop \
  --timeout-graceful-shutdown 30 \
  --limit-max-requests 10000
```

### Docker

```bash
docker build -t crispix-tool .
docker run -p 8000:8000 --env-file .env crispix-tool
```

## 项目结构

```
crispix-tool/
├── pyproject.toml          # 依赖声明
├── Dockerfile
├── .env.example
├── pytest.ini
├── README.md
├── src/
│   ├── main.py             # FastAPI 入口
│   ├── dependencies.py     # 依赖注入（Chain 单例创建）
│   ├── config/             # 配置管理
│   │   ├── settings.py     # 全局配置（pydantic-settings）
│   │   ├── cache.py        # TTLCache 内存缓存
│   │   ├── observability.py # structlog / Prometheus / OpenTelemetry
│   │   └── prompt_loader.py # YAML Prompt 加载器
│   ├── middleware.py        # RequestID / Exception / Timeout / AccessLog 中间件
│   ├── models/             # 请求/响应 Pydantic 模型
│   │   ├── requests.py     # 搜索 + 沙箱请求模型
│   │   └── responses.py    # 搜索 + 沙箱响应模型
│   ├── providers/          # 各 Provider 实现
│   │   ├── base.py         # 抽象基类（SearchProvider / SearchResult）
│   │   ├── tavily.py       # Tavily 文本搜索（主 Provider）
│   │   ├── firecrawl.py    # Firecrawl 文本搜索（降级）+ 网页抓取
│   │   ├── aliyun.py       # 阿里百炼 以图搜图 + 文搜图
│   │   └── sandbox.py      # E2B 沙箱（生命周期管理 + 文件操作）
│   ├── chains/             # 降级链
│   │   ├── base.py         # 基类（异常分类、重试、日志限流）
│   │   ├── web_search.py   # 文本搜索降级链（Tavily → Firecrawl）
│   │   ├── image_search.py # 以图搜图降级链
│   │   ├── text_to_image_search.py  # 文搜图降级链
│   │   └── fetch.py        # 网页抓取降级链
│   └── routes/             # REST API 路由
│       ├── search.py       # 搜索端点（web / image / text-to-image / fetch）
│       ├── sandbox.py      # 沙箱端点（bash / file 操作）
│       └── health.py       # 健康检查（/health / /ready）
└── tests/
```

## 架构亮点

### 文本搜索降级链

Tavily 优先搜索（专为 AI Agent 设计的 API，返回 title + url + snippet + score），失败后自动降级到 Firecrawl Search API（返回 title + url + description），全部失败返回空结果。

### 全链路超时预算

```
TimeoutMiddleware: 150s → Chain 总超时: 25s
  → Tavily:    10s → 失败降级
  → Firecrawl: 15s → 兜底
  → 最坏: 返回空结果 + fallback_triggered=true
```

### 异常分类与重试

| 异常 | 重试 | 降级 |
|------|------|------|
| `ConnectTimeout` | 重试 1 次 | 降级 |
| `ReadTimeout` | 不重试 | 降级 |
| `RateLimitError` (429) | 不重试 | 降级 |
| `APIStatusError` (5xx) | 不重试 | 降级 |
| `AuthenticationError` (401) | 不重试 | 直接报错 |

### 图片搜索模型回复

阿里百炼以图搜图和文搜图在返回结构化图片列表的同时，还会返回模型的精选推荐文本（`model_reply` 字段），包含每张图片的风格描述和适用场景建议。

### 日志限流

同一 Provider 同一错误类型，5 秒内只打一条日志，避免 Provider 故障时日志爆炸。

## 技术栈

- **Web 框架**：FastAPI >= 0.115
- **ASGI Server**：uvicorn + uvloop
- **HTTP 客户端**：OpenAI SDK（AsyncOpenAI）+ httpx
- **沙箱**：E2B SDK（云端 Linux 沙箱）
- **可观测性**：structlog + Prometheus + OpenTelemetry
- **缓存**：cachetools.TTLCache（内存）
- **数据校验**：Pydantic v2
- **配置管理**：pydantic-settings