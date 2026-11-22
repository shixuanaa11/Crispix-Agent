# crispix-tool API 接口文档

> 版本：v1.0 | Base URL：`http://localhost:8000` | 在线文档：`http://localhost:8000/docs`

---

## 目录

- [1. 通用说明](#1-通用说明)
- [2. 文本搜索](#2-文本搜索)
- [3. 以图搜图](#3-以图搜图)
- [4. 网页抓取](#4-网页抓取)
- [5. 健康检查](#5-健康检查)
- [6. 错误码](#6-错误码)
- [7. 状态码](#7-状态码)

---

## 1. 通用说明

### 请求头

| 头 | 必需 | 说明 |
|------|------|------|
| `Content-Type` | 是 | `application/json` |
| `X-Request-ID` | 否 | 请求追踪 ID，不传则自动生成 UUID |

### 链路追踪

每个响应头中会返回 `X-Request-ID`，搜索日志/排查问题时需提供此 ID。

### 响应公共字段

搜索结果接口的响应结构如下：

| 字段 | 类型 | 说明 |
|------|------|------|
| `results` | `array` | 搜索结果列表，可能为空数组 |
| `results[].title` | `string` | 结果标题 |
| `results[].url` | `string` | 结果链接 |
| `results[].snippet` | `string` | 结果摘要 / 正文片段 |
| `results[].source` | `string` | 来源 Provider（`volcengine` / `tavily` / `firecrawl` / `aliyun` / `httpx`） |
| `results[].score` | `float` or `null` | 相关性分数（仅 Tavily 有值） |
| `provider_used` | `string` | 实际返回结果的 Provider，全失败时为 `"none"` |
| `fallback_triggered` | `boolean` | 是否触发了降级 |
| `latency_ms` | `float` | 端到端耗时（毫秒） |

---

## 2. 文本搜索

**主备并发竞速 + 兜底降级**。火山方舟与 Tavily 同时发起请求，取最快结果；失败自动降级。

### 请求

```
POST /api/v1/search/web
Content-Type: application/json
```

**请求体：**

| 字段 | 类型 | 必需 | 默认值 | 说明 |
|------|------|------|--------|------|
| `query` | `string` | 是 | — | 搜索关键词，1-500 字符 |
| `max_results` | `integer` | 否 | `5` | 返回结果数量，1-10 |
| `topic` | `string` | 否 | `"general"` | 搜索主题：`general` / `news` / `design` / `ecommerce` |

**请求示例：**

```json
{
  "query": "Python FastAPI 最佳实践",
  "max_results": 5,
  "topic": "general"
}
```

### 响应

**200 — 成功（有结果）：**

```json
{
  "results": [
    {
      "title": "FastAPI 入门教程",
      "url": "https://fastapi.tiangolo.com/zh/",
      "snippet": "FastAPI 是一个现代、高性能的 Python Web 框架，用于构建 API...",
      "source": "volcengine",
      "score": null
    },
    {
      "title": "PyPI · fastapi",
      "url": "https://pypi.org/project/fastapi/",
      "snippet": "FastAPI framework, high performance, easy to learn...",
      "source": "volcengine",
      "score": null
    }
  ],
  "provider_used": "volcengine",
  "fallback_triggered": false,
  "latency_ms": 845.2
}
```

**200 — 降级成功（主 Provider 失败，备用 Provider 返回）：**

```json
{
  "results": [
    {
      "title": "Python FastAPI Tutorial",
      "url": "https://realpython.com/fastapi-python-web-apis/",
      "snippet": "In this tutorial, you'll learn how to build a web API with FastAPI...",
      "source": "tavily",
      "score": 0.92
    }
  ],
  "provider_used": "tavily",
  "fallback_triggered": true,
  "latency_ms": 3200.5
}
```

**200 — 全部失败（无结果）：**

```json
{
  "results": [],
  "provider_used": "none",
  "fallback_triggered": true,
  "latency_ms": 25000.0
}
```

**curl 示例：**

```bash
curl -X POST http://localhost:8000/api/v1/search/web \
  -H "Content-Type: application/json" \
  -H "X-Request-ID: my-trace-001" \
  -d '{
    "query": "Python 异步编程",
    "max_results": 3,
    "topic": "general"
  }'
```

### 降级流程

```
请求进入
  │
  ├── 8s: 火山方舟 + Tavily 并发竞速
  │     ├── 火山方舟先返回 → 用火山方舟结果 ✓
  │     ├── Tavily 先返回   → 用 Tavily 结果 ✓
  │     └── 两者都失败      → 进入兜底
  │
  └── 剩余时间: Tavily 兜底
        ├── 成功 → 返回结果（fallback_triggered=true）
        └── 失败 → 返回空结果
```

---

## 3. 以图搜图

通过阿里云百炼 qwen-vl 系列模型，根据输入图片搜索视觉相似的图片。

### 请求

```
POST /api/v1/search/image
Content-Type: application/json
```

**请求体：**

| 字段 | 类型 | 必需 | 默认值 | 说明 |
|------|------|------|--------|------|
| `image_url` | `string` | 是 | — | 图片公网 URL（需可公网访问） |
| `description` | `string` | 否 | `""` | 对图片的文字描述，最多 200 字符 |

**请求示例：**

```json
{
  "image_url": "https://example.com/design.jpg",
  "description": "找相似风格的 UI 设计"
}
```

### 响应

**200 — 成功：**

```json
{
  "results": [
    {
      "title": "Modern Dashboard UI",
      "url": "https://dribbble.com/shots/12345",
      "snippet": "",
      "source": "aliyun",
      "score": null
    },
    {
      "title": "Admin Panel Design",
      "url": "https://behance.net/gallery/67890",
      "snippet": "",
      "source": "aliyun",
      "score": null
    }
  ],
  "provider_used": "aliyun",
  "fallback_triggered": false,
  "latency_ms": 3120.8
}
```

**200 — 失败（返回空结果）：**

```json
{
  "results": [],
  "provider_used": "none",
  "fallback_triggered": true,
  "latency_ms": 5000.0
}
```

**curl 示例：**

```bash
curl -X POST http://localhost:8000/api/v1/search/image \
  -H "Content-Type: application/json" \
  -d '{
    "image_url": "https://example.com/photo.jpg",
    "description": "找相似风格的设计"
  }'
```

---

## 4. 网页抓取

抓取指定网页的内容，支持 Markdown 正文和品牌参数提取。

### 请求

```
POST /api/v1/search/fetch
Content-Type: application/json
```

**请求体：**

| 字段 | 类型 | 必需 | 默认值 | 说明 |
|------|------|------|--------|------|
| `url` | `string` | 是 | — | 目标网页 URL |
| `mode` | `string` | 否 | `"markdown"` | `markdown`=正文 / `branding`=品牌参数 / `brief`=摘要 |

**请求示例：**

```json
{
  "url": "https://example.com/article",
  "mode": "markdown"
}
```

### 响应

**200 — 成功（markdown 模式）：**

```json
{
  "results": [
    {
      "title": "文章标题",
      "url": "https://example.com/article",
      "snippet": "# 文章标题\n\n这是文章的正文内容，以 Markdown 格式返回...",
      "source": "firecrawl",
      "score": null
    }
  ],
  "provider_used": "firecrawl",
  "fallback_triggered": false,
  "latency_ms": 1500.3
}
```

**200 — 成功（branding 模式）：**

```json
{
  "results": [
    {
      "title": "https://example.com",
      "url": "https://example.com",
      "snippet": "{'primaryColor': '#1a73e8', 'fonts': ['Inter', 'sans-serif']}",
      "source": "firecrawl",
      "score": null
    }
  ],
  "provider_used": "firecrawl",
  "fallback_triggered": false,
  "latency_ms": 2100.7
}
```

**200 — 降级（httpx 兜底）：**

```json
{
  "results": [
    {
      "title": "https://example.com",
      "url": "https://example.com",
      "snippet": "<!DOCTYPE html><html>...",
      "source": "httpx",
      "score": null
    }
  ],
  "provider_used": "httpx",
  "fallback_triggered": true,
  "latency_ms": 3200.1
}
```

**200 — 失败（返回空结果）：**

```json
{
  "results": [],
  "provider_used": "none",
  "fallback_triggered": true,
  "latency_ms": 10000.0
}
```

**curl 示例：**

```bash
# 抓取 Markdown 正文
curl -X POST http://localhost:8000/api/v1/search/fetch \
  -H "Content-Type: application/json" \
  -d '{"url": "https://example.com", "mode": "markdown"}'

# 提取品牌参数
curl -X POST http://localhost:8000/api/v1/search/fetch \
  -H "Content-Type: application/json" \
  -d '{"url": "https://example.com", "mode": "branding"}'
```

---

## 5. 健康检查

### 存活检查

```
GET /health
```

**响应示例：**

```json
{
  "status": "ok"
}
```

### 就绪检查

```
GET /ready
```

**响应示例：**

```json
{
  "status": "ok",
  "providers": {
    "volcengine": "ok",
    "tavily": "ok",
    "aliyun": "ok",
    "firecrawl": "ok"
  }
}
```

**部分 Provider 不可用：**

```json
{
  "status": "degraded",
  "providers": {
    "volcengine": "degraded",
    "tavily": "ok",
    "aliyun": "down",
    "firecrawl": "ok"
  }
}
```

**curl 示例：**

```bash
curl http://localhost:8000/health
curl http://localhost:8000/ready
```

---

## 6. 错误码

| HTTP 状态码 | `error` 字段 | 说明 |
|-------------|-------------|------|
| 200 | — | 正常返回（即使结果为空） |
| 422 | — | 请求参数校验失败，Pydantic 自动返回详细错误 |
| 500 | `internal_error` | 未预期的内部错误（由 ExceptionMiddleware 兜底） |
| 504 | `upstream_timeout` | 请求超过 25s 硬超时 |

### 422 参数校验失败示例

```json
{
  "detail": [
    {
      "type": "string_too_long",
      "loc": ["body", "query"],
      "msg": "String should have at most 500 characters",
      "input": "...",
      "ctx": { "max_length": 500 }
    }
  ]
}
```

### 500 内部错误示例

```json
{
  "error": "internal_error",
  "request_id": "a1b2c3d4-e5f6-7890-abcd-ef1234567890",
  "detail": "An unexpected error occurred"
}
```

### 504 超时示例

```json
{
  "error": "upstream_timeout",
  "detail": "Request timed out after 25.0s"
}
```

---

## 7. 状态码

| 状态码 | 含义 |
|--------|------|
| `200` | 成功（即使 `results` 为空） |
| `422` | 请求参数校验失败 |
| `500` | 内部错误 |
| `504` | 请求超时（25s） |

---

## 附录：provider_used 可能值

| 值 | 来源 | 说明 |
|------|------|------|
| `volcengine` | 火山方舟 | 联网搜索 |
| `tavily` | Tavily | 英文搜索兜底 |
| `aliyun` | 阿里云百炼 | 以图搜图 |
| `firecrawl` | Firecrawl | 网页抓取 |
| `httpx` | 本地 httpx | 网页抓取兜底 |
| `none` | — | 全部 Provider 失败 |