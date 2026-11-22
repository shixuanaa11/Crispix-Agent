# crispix-tool — 项目技术文档

**版本：v3.0 | 日期：2026-06-25 | 状态：新建项目**

---

## 目录

1. [项目概述](#1-项目概述)
2. [技术选型](#2-技术选型)
3. [项目文件分层](#3-项目文件分层)
4. [核心设计](#4-核心设计)
5. [Provider 实现规范](#5-provider-实现规范)
6. [Prompt 设计](#6-prompt-设计)
7. [中间件与韧性设计](#7-中间件与韧性设计)
8. [API 接口规范](#8-api-接口规范)
9. [可观测性设计](#9-可观测性设计)
10. [配置管理](#10-配置管理)
11. [部署与运维](#11-部署与运维)
12. [开发指南](#12-开发指南)

---

## 1. 项目概述

### 1.1 定位

crispix-tool 是一个轻量级的 **多 Provider 聚合代理服务**，为 Crispix Agent（Java / Spring Boot）提供统一的搜索与 AI 能力接口。它封装了阿里云百炼、火山方舟、Firecrawl、Tavily 等云平台的 API 调用，对内暴露简洁的 REST 接口。

### 1.2 核心职责

- 聚合多家 Provider 的搜索能力（文本搜索、网页抓取、以图搜图）
- 实现 Provider 链式降级：优先 → 备用 → 兜底
- 提供 Result Cache（TTL 5 分钟）
- 统一的可观测性（结构化日志 / Metrics / Trace）
- 不参与 Crispix Agent 的推理与决策——仅做 API 代理

### 1.3 边界

| 在 crispix-tool 内 | 不在 crispix-tool 内 |
|-------------------|---------------------|
| Provider 调用与降级 | Agent 推理（ReAct / Plan-Solve） |
| 搜索结果缓存 | 对话记忆 |
| LLM 调用记录 | 工具选择与编排 |
| 限流与重试 | 用户会话管理 |

---

## 2. 技术选型

### 2.1 运行时

| 组件 | 选型 | 版本 | 说明 |
|------|------|------|------|
| 语言 | Python | 3.12+ | 阿里/火山 SDK 的 Python 生态更成熟 |
| Web 框架 | FastAPI | >=0.115 | async 原生，Pydantic 集成，OpenAPI 自生成 |
| ASGI Server | uvicorn | >=0.30 | FastAPI 官方推荐 |
| 数据校验 | Pydantic | >=2.0 | 请求/响应模型 + Settings 管理 |
| HTTP 客户端 | OpenAI SDK | >=1.50 | 统一阿里/火山的 Responses API 调用 |

### 2.2 Provider SDK

| Provider | SDK | 用途 |
|----------|-----|------|
| 阿里云百炼 | OpenAI SDK（`base_url` 适配） | image_search（以图搜图） |
| 火山方舟 | OpenAI SDK（`base_url` 适配） | web_search（联网搜索） |
| Firecrawl | `firecrawl-py` >=2.0 | 网页抓取 + Branding 提取 |
| Tavily | `tavily-python` >=0.5 | 英文搜索兜底 |

> **为什么不统一用 OpenAI SDK**：Firecrawl 和 Tavily 不是 OpenAI 兼容协议，各自有专用 Python 库。Provider 基类隔离了差异，Gateway 上层不感知。

### 2.3 可观测性

| 组件 | 选型 | 版本 | 说明 |
|------|------|------|------|
| 结构化日志 | structlog | >=24.0 | JSON 格式，按字段检索（trace_id / provider / latency） |
| Metrics | prometheus-fastapi-instrumentator | >=7.0 | 自动采集 HTTP 指标，手动追加业务 Counter/Histogram |
| Trace | OpenTelemetry SDK | >=1.27 | trace_id 跨 Crispix → Gateway → Provider 透传 |
| LLM 语义约定 | opentelemetry-semantic-conventions-ai | >=0.4 | gen_ai.* 标准属性 |

### 2.4 运维

| 组件 | 选型 | 说明 |
|------|------|------|
| 缓存 | `cachetools.TTLCache` | 内存缓存，5 分钟 TTL，不引入 Redis |
| 重试 | OpenAI SDK 内置 `max_retries` | 替代 tenacity |
| 容器化 | Docker + uvicorn | 阿里云 ACK / ECS 部署 |

### 2.5 不引入的

| 不用的 | 理由 |
|--------|------|
| Redis | 单服务缓存用内存，不加外部依赖 |
| LangChain / AgentScope | Gateway 不做模型推理与工具选择 |
| Celery / 消息队列 | 不需要异步任务 |
| SQLAlchemy / 数据库 | 不持久化 |
| gRPC | REST JSON 对 Crispix 的 Feign 更友好 |

---

## 3. 项目文件分层

### 3.1 完整文件清单

```
crispix-tool/
│
├── pyproject.toml                 # PEP 621: 元数据 + 依赖声明
├── Dockerfile                     # 多阶段构建
├── .env.example                   # 环境变量模板（不含真实密钥）
├── .gitignore
│
├── src/
│   ├── __init__.py
│   │
│   ├── main.py                    # FastAPI app 创建 + lifespan + router 注册
│   ├── config.py                  # pydantic-settings: 所有配置项定义
│   ├── observability.py           # structlog / prometheus / otel 初始化函数
│   ├── middleware.py               # 请求 ID / 异常兜底 / 超时 中间件
│   ├── cache.py                   # cachetools.TTLCache 单例
│   ├── dependencies.py            # FastAPI Depends: 注入 chain 实例
│   │
│   ├── models/
│   │   ├── __init__.py
│   │   ├── requests.py            # WebSearchRequest, ImageSearchRequest, FetchRequest
│   │   └── responses.py           # SearchResultItem, SearchResponse
│   │
│   ├── prompts/                    # ★ YAML 格式的 Prompt 目录
│   │   ├── __init__.py
│   │   ├── loader.py              # YAML Prompt 加载器（单例缓存）
│   │   ├── web_search.yaml        # 文本搜索 agent 的 system prompt
│   │   ├── image_search.yaml      # 以图搜图 agent 的 system prompt
│   │   └── fetch.yaml             # 网页抓取 agent 的 system prompt
│   │
│   ├── providers/
│   │   ├── __init__.py
│   │   ├── base.py                # SearchProvider(ABC) + SearchResult + SearchResponse
│   │   ├── volcengine.py          # VolcengineProvider: OpenAI SDK → web_search
│   │   ├── aliyun.py              # AliyunImageSearchProvider: OpenAI SDK → image_search
│   │   ├── firecrawl.py           # FirecrawlProvider: firecrawl-py → scrape
│   │   └── tavily.py              # TavilyProvider: tavily-python → search
│   │
│   ├── chains/
│   │   ├── __init__.py
│   │   ├── base.py                # 降级链通用逻辑（缓存、Provider 遍历、超时）
│   │   ├── web_search.py          # WebSearchChain: topic 路由 + Provider 降级
│   │   ├── image_search.py        # ImageSearchChain: 百炼 → Bing 降级
│   │   └── fetch.py               # FetchChain: Firecrawl → httpx 降级
│   │
│   └── routes/
│       ├── __init__.py
│       ├── search.py              # POST /api/v1/search/web|image|fetch
│       └── health.py              # GET /health, GET /ready, GET /metrics
│
└── tests/
    ├── __init__.py
    ├── conftest.py                 # pytest fixtures: mock OpenAI, mock Firecrawl
    ├── test_providers/
    │   ├── test_volcengine.py
    │   ├── test_aliyun.py
    │   ├── test_firecrawl.py
    │   └── test_tavily.py
    ├── test_chains/
    │   ├── test_web_search.py
    │   └── test_fetch.py
    └── test_routes/
        └── test_search.py
```

### 3.2 各文件职责

| 文件 | 职责 | 对外暴露 |
|------|------|---------|
| `main.py` | FastAPI app 创建、lifespan、router 注册 | `app` 对象 |
| `config.py` | 所有环境变量 → `Settings` 单例 | `settings` |
| `observability.py` | `setup_logging()`, `setup_metrics(app)`, `setup_tracing(app)` | 初始化函数 |
| `middleware.py` | `RequestIDMiddleware`, `ExceptionMiddleware`, `TimeoutMiddleware` | 中间件类 |
| `cache.py` | `TTLCache(maxsize=2000, ttl=300)` | `cache` 对象 |
| `dependencies.py` | `get_web_search_chain()`, `get_image_search_chain()`, `get_fetch_chain()` | FastAPI `Depends` |
| `models/requests.py` | Pydantic 请求模型，含 Field 校验 | `WebSearchRequest` 等 |
| `models/responses.py` | Pydantic 响应模型 | `SearchResponse` 等 |
| `providers/base.py` | `SearchProvider(ABC)`, `SearchResult`, `SearchResponse` | 抽象基类 |
| `providers/prompts.py` | System prompt 模板字符串 | `WEB_SEARCH_PROMPT` 等 |
| `providers/volcengine.py` | 火山方舟实现 | `VolcengineProvider` |
| `providers/aliyun.py` | 阿里百炼实现 | `AliyunImageSearchProvider` |
| `providers/firecrawl.py` | Firecrawl 实现 | `FirecrawlProvider` |
| `providers/tavily.py` | Tavily 实现 | `TavilyProvider` |
| `chains/base.py` | 降级链基类：缓存命中、遍历 Provider、超时控制 | `BaseChain` |
| `chains/web_search.py` | topic 路由 + 多 Provider 降级 | `WebSearchChain` |
| `chains/image_search.py` | 以图搜图降级链 | `ImageSearchChain` |
| `chains/fetch.py` | 网页抓取降级链 | `FetchChain` |
| `routes/search.py` | 三个 POST 端点 | APIRouter |
| `routes/health.py` | 健康检查 + metrics 端点 | APIRouter |

### 3.3 分层依赖方向

```
routes/ ──→ chains/ ──→ providers/ ──→ SDK (openai / firecrawl-py / tavily)
  │            │
  ├──→ models/ ←──┤
  │               │
  └──→ dependencies.py (注入 chain)
```

规则：**上层可以依赖下层，下层禁止 import 上层。** `models/` 是共享层，被所有层引用。

---

## 4. 核心设计

### 4.1 Provider 抽象基类

```python
# src/providers/base.py
from abc import ABC, abstractmethod
from dataclasses import dataclass, field
from typing import Optional

@dataclass
class SearchResult:
    """统一的搜索结果模型——所有 Provider 返回此结构"""
    title: str
    url: str
    snippet: str
    source: str              # provider name, e.g. "volcengine"
    score: Optional[float] = None

@dataclass
class SearchResponse:
    results: list[SearchResult] = field(default_factory=list)
    provider_used: str = ""
    fallback_triggered: bool = False
    latency_ms: float = 0.0

class SearchProvider(ABC):
    """搜索 Provider 抽象基类"""

    @property
    @abstractmethod
    def name(self) -> str: ...

    @abstractmethod
    async def search(self, query: str, max_results: int = 5) -> list[SearchResult]:
        """执行搜索，返回统一结果列表"""
        ...

    async def health_check(self) -> bool:
        """快速可用性检查，默认返回 True"""
        return True
```

### 4.2 降级链模式

```python
# src/chains/web_search.py
import asyncio
import time
import structlog
from src.cache import cache
from src.models.responses import SearchResponse

logger = structlog.get_logger(__name__)

class WebSearchChain:
    """文本搜索 Provider 链——主备并发竞速 + 兜底降级"""

    CHAIN_TOTAL_TIMEOUT = 25.0

    def __init__(self, primary: SearchProvider, backup: SearchProvider,
                 fallback: SearchProvider):
        self.primary = primary
        self.backup = backup
        self.fallback = fallback

    async def search(self, query: str, max_results: int = 5) -> SearchResponse:
        cache_key = f"web:{query}:{max_results}"
        if cache_key in cache:
            return cache[cache_key]

        t0 = time.monotonic()

        # ===== 第一阶段: 主备并发竞速 =====
        primary_task = asyncio.create_task(self._try_with_retry(self.primary, query, max_results))
        backup_task  = asyncio.create_task(self._try_with_retry(self.backup, query, max_results))

        done, pending = await asyncio.wait(
            [primary_task, backup_task],
            timeout=self.PROVIDER_TIMEOUTS[self.primary.name],
            return_when=asyncio.FIRST_COMPLETED,
        )

        for task in pending:
            task.cancel()

        for task in done:
            try:
                results = task.result()
                if results:
                    for t in done:
                        if t is not task: t.cancel()
                    return self._build_response(results,
                        self.primary.name if task is primary_task else self.backup.name,
                        False, t0)
            except Exception:
                continue

        # ===== 第二阶段: 兜底 =====
        try:
            results = await asyncio.wait_for(
                self._try_with_retry(self.fallback, query, max_results),
                timeout=self.CHAIN_TOTAL_TIMEOUT - (time.monotonic() - t0)
            )
            if results:
                return self._build_response(results, self.fallback.name, True, t0)
        except (asyncio.TimeoutError, Exception):
            pass

        # 全部失败——返回空结果，不抛异常
        return SearchResponse(
            results=[], provider_used="none", fallback_triggered=True,
            latency_ms=round((time.monotonic() - t0) * 1000, 1)
        )
```

### 4.3 缓存

```python
# src/cache.py
from cachetools import TTLCache

# 最大 2000 条，每条存活 300 秒（5 分钟）
cache: TTLCache = TTLCache(maxsize=2000, ttl=300)
```

---

## 5. Provider 实现规范

### 5.1 火山方舟 — 联网搜索

```python
# src/providers/volcengine.py
from openai import AsyncOpenAI
from src.config import settings
from src.prompts.loader import prompts

class VolcengineProvider(SearchProvider):

    def __init__(self):
        self.client = AsyncOpenAI(
            base_url=settings.volcengine_base_url,
            api_key=settings.volcengine_api_key,
            max_retries=0,
            timeout=httpx.Timeout(connect=5.0, read=10.0, write=5.0, pool=5.0),
        )

    @property
    def name(self) -> str:
        return "volcengine"

    async def search(self, query: str, max_results: int = 5) -> list[SearchResult]:
        p = prompts.get("web_search")
        resp = await self.client.responses.create(
            model=settings.volcengine_model,
            input=[
                {"role": "system", "content": p.system},
                {"role": "user",   "content": p.user_template.format(
                    query=query, max_results=max_results
                )},
            ],
            tools=[{"type": "web_search"}],
        )
        return self._extract_results(resp)

    def _extract_results(self, resp) -> list[SearchResult]:
        results = []
        for item in resp.output:
            if getattr(item, "type", None) == "web_search_call":
                data = item.output  # JSON string or dict
                if isinstance(data, str):
                    import json
                    data = json.loads(data)
                for r in (data or []):
                    results.append(SearchResult(
                        title=r.get("title", ""),
                        url=r.get("url", r.get("link", "")),
                        snippet=r.get("snippet", r.get("content", "")),
                        source="volcengine",
                    ))
        return results
```

### 5.2 阿里百炼 — 以图搜图

```python
# src/providers/aliyun.py
from openai import AsyncOpenAI
from src.config import settings

class AliyunImageSearchProvider(SearchProvider):

    def __init__(self):
        self.client = AsyncOpenAI(
            base_url=f"https://{settings.aliyun_workspace_id}.cn-beijing.maas.aliyuncs.com/compatible-mode/v1",
            api_key=settings.aliyun_api_key,
            max_retries=0,
            timeout=httpx.Timeout(connect=5.0, read=15.0, write=5.0, pool=5.0),
        )

    @property
    def name(self) -> str:
        return "aliyun"

    async def search_by_url(self, image_url: str, description: str = "",
                            max_results: int = 10) -> list[SearchResult]:
        desc = description or "找与这张图片视觉相似的图片"
        resp = await self.client.responses.create(
            model=settings.aliyun_model,
            input=[...],
            tools=[{"type": "image_search"}],
        )
        return self._extract_results(resp)
```

### 5.3 Firecrawl — 网页抓取

```python
# src/providers/firecrawl.py
from firecrawl import FirecrawlApp
from .base import SearchProvider, SearchResult

class FirecrawlProvider(SearchProvider):

    def __init__(self, api_key: str):
        self.app = FirecrawlApp(api_key=api_key)

    @property
    def name(self) -> str:
        return "firecrawl"

    async def search(self, query: str, max_results: int = 1) -> list[SearchResult]:
        # query 在这里是 URL
        result = self.app.scrape_url(query, params={
            "formats": ["markdown"],
            "onlyMainContent": True,
        })
        return [SearchResult(
            title=result.get("metadata", {}).get("title", query),
            url=query,
            snippet=result.get("markdown", "")[:2000],
            source="firecrawl",
        )]

    async def scrape_branding(self, url: str) -> dict | None:
        """提取品牌设计参数（颜色、字体、Logo）"""
        result = self.app.scrape_url(url, params={"formats": ["branding"]})
        return result.get("branding")
```

---

## 6. Prompt 设计

### 6.1 设计原则

1. **YAML 管理，代码加载**——Prompt 不写死在 Python 字符串里，每个 agent 对应一个 `.yaml` 文件
2. **最小化指令**——prompt 越短，模型遵循度越高
3. **结构先行**——先定义输出格式，再定义行为约束
4. **禁止废话**——显式禁止模型输出寒暄、总结、建议
5. **加载器单例**——启动时一次性加载全部 YAML，运行时 O(1) 取出

### 6.2 YAML 加载器

```python
# src/prompts/loader.py
import yaml
from pathlib import Path
from dataclasses import dataclass, field

_PROMPT_DIR = Path(__file__).parent

@dataclass(frozen=True)
class AgentPrompt:
    """单个 agent 的 Prompt 定义"""
    name: str
    description: str
    system: str
    user_template: str
    variables: list[str] = field(default_factory=list)

class PromptLoader:
    """启动时加载全部 YAML，提供按 agent 名获取的 O(1) 接口"""

    _instance = None

    def __new__(cls):
        if cls._instance is None:
            cls._instance = super().__new__(cls)
            cls._instance._prompts: dict[str, AgentPrompt] = {}
            cls._instance._load_all()
        return cls._instance

    def _load_all(self):
        for yaml_file in _PROMPT_DIR.glob("*.yaml"):
            with open(yaml_file, "r", encoding="utf-8") as f:
                data = yaml.safe_load(f)
            prompt = AgentPrompt(
                name=data["name"],
                description=data["description"],
                system=data["system"],
                user_template=data["user"],
                variables=data.get("variables", []),
            )
            self._prompts[prompt.name] = prompt

    def get(self, name: str) -> AgentPrompt:
        if name not in self._prompts:
            raise KeyError(f"Prompt '{name}' not found. Available: {list(self._prompts.keys())}")
        return self._prompts[name]

    def list_all(self) -> dict[str, str]:
        return {k: v.description for k, v in self._prompts.items()}


# 全局单例
prompts = PromptLoader()
```

### 6.3 web_search.yaml

```yaml
# src/prompts/web_search.yaml
# 文本搜索 agent —— 火山方舟 web_search 工具
# 适用 Provider: volcengine（火山方舟）

name: web_search
description: 从互联网搜索文本信息，返回标题、URL、摘要

system: |
  你是搜索代理。你的唯一任务是根据用户查询调用 web_search 工具，从互联网检索信息。

  规则:
  1. 必须调用 web_search 工具——这是你唯一可用工具
  2. 不要在搜索结果前输出任何文本（不要寒暄、不要"我来帮您搜索"）
  3. 不要对搜索结果做总结、分析或建议
  4. 如果搜索结果为空，不编造内容，如实返回空
  5. 保留搜索结果的原始 title、url、snippet 字段

user: |
  搜索以下内容:
  {query}

  要求: 返回 {max_results} 条结果。

variables:
  - query
  - max_results
```

### 6.4 image_search.yaml

```yaml
# src/prompts/image_search.yaml
# 以图搜图 agent —— 阿里百炼 image_search 工具
# 适用 Provider: aliyun（阿里百炼）

name: image_search
description: 根据输入图片从互联网搜索视觉相似图片

system: |
  你是图片搜索代理。你的唯一任务是根据输入图片调用 image_search 工具，从互联网检索视觉相似的图片。

  规则:
  1. 必须调用 image_search 工具——这是你唯一可用工具
  2. 不要在搜索结果前输出任何文本（不要寒暄、不要"我来帮您搜索"）
  3. 不要对搜索结果做评价、分析或建议
  4. 如果搜索结果为空，不编造内容，如实返回空
  5. 保留搜索结果的原始 title、url 字段

user: |
  {description}

  要求: 仅调用 image_search，不做其他操作。

variables:
  - description
```

### 6.5 fetch.yaml

```yaml
# src/prompts/fetch.yaml
# 网页抓取 agent —— Firecrawl scrape 工具
# 注意: Firecrawl 本身不走 LLM，此 prompt 用于将来可选的 LLM 提取增强

name: fetch
description: 抓取网页内容并提取关键信息（可选 LLM 增强）

system: |
  你是网页内容提取代理。根据输入的网页内容提取关键信息。

  规则:
  1. 只提取与用户查询相关的信息
  2. 保持原文准确性，不添加个人理解
  3. 用中文组织输出

user: |
  从以下网页内容中，提取与"{topic}"相关的关键信息:

  {content}

variables:
  - topic
  - content
```

### 6.6 Provider 中使用加载的 Prompt

```python
# src/providers/volcengine.py
from src.prompts.loader import prompts

class VolcengineProvider(SearchProvider):

    async def search(self, query: str, max_results: int = 5) -> list[SearchResult]:
        p = prompts.get("web_search")

        resp = self.client.responses.create(
            model="doubao-seed-2-1-pro",
            input=[
                {"role": "system", "content": p.system},
                {"role": "user",   "content": p.user_template.format(
                    query=query, max_results=max_results
                )},
            ],
            tools=[{"type": "web_search"}],
        )
        return self._extract_results(resp)


# src/providers/aliyun.py
from src.prompts.loader import prompts

class AliyunImageSearchProvider(SearchProvider):

    async def search_by_url(self, image_url: str, description: str = "",
                            max_results: int = 10) -> list[SearchResult]:
        p = prompts.get("image_search")
        desc = description or "找与这张图片视觉相似的图片"

        resp = self.client.responses.create(
            model="qwen3.7-plus",
            input=[
                {"role": "system", "content": p.system},
                {"role": "user", "content": [
                    {"type": "input_image", "image_url": image_url},
                    {"type": "input_text", "text": p.user_template.format(
                        description=desc
                    )},
                ]},
            ],
            tools=[{"type": "image_search"}],
        )
        return self._extract_results(resp)
```

### 6.7 Prompt 文件规范

| 规范 | 说明 |
|------|------|
| 文件名 | `<agent_name>.yaml`，与 `name` 字段一致 |
| 编码 | UTF-8 |
| system 字段 | 系统提示词，YAML 多行文本（`\|` 保留换行） |
| user 字段 | 用户消息模板，`{variable}` 占位符 |
| variables 字段 | 模板中所有占位符的列表，用于校验 |
| description 字段 | 一句话说明，供调试和工具列表展示 |

---

## 7. 中间件与韧性设计

### 7.1 中间件链

请求经过的中间件顺序：

```
1. RequestIDMiddleware     → 生成 request_id，注入 structlog 上下文
2. ExceptionMiddleware     → 兜底捕获未处理异常，统一 500 响应格式
3. TimeoutMiddleware       → 请求级硬超时 25s
4. CORSMiddleware          → （仅开发环境启用）
```

#### RequestIDMiddleware

```python
# src/middleware.py
import uuid
import structlog
from fastapi import Request
from starlette.middleware.base import BaseHTTPMiddleware

class RequestIDMiddleware(BaseHTTPMiddleware):
    async def dispatch(self, request: Request, call_next):
        request_id = request.headers.get("X-Request-ID", str(uuid.uuid4()))
        request.state.request_id = request_id
        structlog.contextvars.bind_contextvars(request_id=request_id)
        response = await call_next(request)
        response.headers["X-Request-ID"] = request_id
        return response
```

#### ExceptionMiddleware

```python
class ExceptionMiddleware(BaseHTTPMiddleware):
    async def dispatch(self, request: Request, call_next):
        try:
            return await call_next(request)
        except Exception:
            logger.exception("unhandled_error",
                path=request.url.path, method=request.method)
            return JSONResponse(
                status_code=500,
                content={
                    "error": "internal_error",
                    "request_id": getattr(request.state, "request_id", None),
                    "detail": "An unexpected error occurred"  # 不泄露堆栈
                }
            )
```

#### TimeoutMiddleware

```python
import asyncio

class TimeoutMiddleware(BaseHTTPMiddleware):
    def __init__(self, app, timeout: float = 25.0):
        super().__init__(app)
        self.timeout = timeout

    async def dispatch(self, request: Request, call_next):
        try:
            return await asyncio.wait_for(call_next(request), timeout=self.timeout)
        except asyncio.TimeoutError:
            logger.warning("request_timeout", path=request.url.path)
            return JSONResponse(
                status_code=504,
                content={"error": "upstream_timeout", "detail": "Request timed out"}
            )
```

---

### 7.2 全链路超时预算

```
Crispix Feign timeout:        30s
  └─ crispix-tool FastAPI:    25s (TimeoutMiddleware)
       └─ Chain 总超时:       25s
            └─ Provider 1:    8s × 2 attempts = 16s max
            └─ Provider 2:    10s × 2 attempts = 20s max
            └─ Provider 3:    10s × 2 attempts = 20s max

最坏情况:
  主 Provider 两次超时 → 备 Provider 一次超时 → 总超时 25s 触发
  → 返回空结果, fallback_triggered=true
  → Crispix 在 25s 内拿到响应，不触发 Feign 30s 超时
```

---

### 7.3 异常分类与重试策略

| 异常 | 重试？ | 降级？ | 原因 |
|------|--------|--------|------|
| `httpx.ConnectTimeout` | ✅ 重试 1 次 | ✅ 降级 | 网络抖动可恢复 |
| `httpx.ReadTimeout` | ❌ 不重试 | ✅ 降级 | Provider 可能正在处理 |
| `openai.RateLimitError` (429) | ❌ 不重试 | ✅ 降级 | 越重试越限流 |
| `openai.APIStatusError` (5xx) | ❌ 不重试 | ✅ 降级 | Provider 内部错误 |
| `openai.AuthenticationError` (401) | ❌ 不重试 | ❌ 直接报错 | 配置问题，降级没用 |
| `openai.PermissionDeniedError` (403) | ❌ 不重试 | ❌ 直接报错 | 权限问题 |
| `pydantic.ValidationError` | ❌ 不重试 | ✅ 降级 + 告警 | Provider 改了响应格式 |
| `asyncio.CancelledError` | ❌ | — | 上游取消，清理后直接抛 |

```python
# src/chains/base.py — 异常分类常量

RETRYABLE = (httpx.ConnectTimeout, httpx.RemoteProtocolError)
FATAL = (openai.AuthenticationError, openai.PermissionDeniedError)

async def _try_with_retry(self, provider, query, max_results):

    for attempt in range(self.max_attempts[provider.name]):
        try:
            return await self._try_once(provider, query, max_results)

        except FATAL as e:
            logger.error("chain.fatal", provider=provider.name, error=type(e).__name__)
            raise  # 不重试，不降级

        except asyncio.CancelledError:
            raise  # 被下游取消，清理后抛

        except RETRYABLE:
            if attempt < self.max_attempts[provider.name] - 1:
                logger.warning("chain.retry", provider=provider.name, attempt=attempt+1)
                await asyncio.sleep(1.0 * (attempt + 1))  # 指数退避
                continue
            raise

        except asyncio.TimeoutError:
            if attempt < self.max_attempts[provider.name] - 1:
                logger.warning("chain.timeout_retry", provider=provider.name, attempt=attempt+1)
                continue
            raise

        except Exception:
            raise  # 其余错误不重试，直接降级
```

---

### 7.4 Provider SDK 重试关闭

OpenAI SDK 和 Firecrawl SDK 内部有自动重试——必须关掉，让 chain 层统一控制：

```python
# 所有 Provider 统一: max_retries=0
self.client = AsyncOpenAI(
    base_url=base_url, api_key=api_key,
    max_retries=0,                              # ★ 关 SDK 重试
    timeout=httpx.Timeout(
        connect=5.0, read=10.0, write=5.0, pool=5.0
    ),
)

# Firecrawl SDK 同理（如果支持）
self.app = FirecrawlApp(api_key=api_key, max_retries=0)
```

---

### 7.5 错误日志限流

Provider 故障时，同一错误 5 秒内只打一条日志，避免日志轰炸：

```python
# src/chains/base.py
from collections import defaultdict
import time

_error_throttle: dict[str, float] = defaultdict(float)

def log_throttled(level: str, provider: str, error: type, interval: float = 5.0):
    key = f"{provider}:{error.__name__}"
    now = time.monotonic()
    if now - _error_throttle[key] > interval:
        _error_throttle[key] = now
        getattr(logger, level)("chain.provider_error",
            provider=provider, error=error.__name__)
```

---

### 7.6 优雅停机

K8s 发 SIGTERM → uvicorn 停止接受新连接 → 等待当前请求完成 → 退出：

```bash
uvicorn src.main:app --host 0.0.0.0 --port 8000 \
  --workers 2 \
  --timeout-graceful-shutdown 30 \
  --limit-max-requests 10000
```

Deployment 配合：

```yaml
terminationGracePeriodSeconds: 40  # > timeout-graceful-shutdown
lifecycle:
  preStop:
    exec:
      command: ["sleep", "30"]
```

---

## 8. API 接口规范

### 7.1 请求/响应模型

```python
# src/models/requests.py
from pydantic import BaseModel, Field
from typing import Optional, Literal

class WebSearchRequest(BaseModel):
    query: str = Field(..., min_length=1, max_length=500, description="搜索关键词")
    max_results: int = Field(default=5, ge=1, le=10)
    topic: Literal["general", "news", "design", "ecommerce"] = "general"

class ImageSearchRequest(BaseModel):
    image_url: str = Field(..., description="图片公网 URL")
    description: str = Field(default="", max_length=200)

class FetchRequest(BaseModel):
    url: str = Field(..., description="目标网页 URL")
    mode: Literal["markdown", "branding", "brief"] = "markdown"


# src/models/responses.py
from pydantic import BaseModel
from typing import Optional

class SearchResultItem(BaseModel):
    title: str
    url: str
    snippet: str
    source: str
    score: Optional[float] = None

class SearchResponse(BaseModel):
    results: list[SearchResultItem]
    provider_used: str
    fallback_triggered: bool = False
    latency_ms: float
```

### 7.2 路由

```python
# src/routes/search.py
from fastapi import APIRouter, HTTPException
from src.models.requests import WebSearchRequest, ImageSearchRequest, FetchRequest
from src.models.responses import SearchResponse

router = APIRouter(prefix="/api/v1/search", tags=["search"])

@router.post("/web", response_model=SearchResponse)
async def web_search(req: WebSearchRequest):
    """文本搜索——按 topic 选择 Provider 链"""
    try:
        return await web_search_chain.search(
            query=req.query,
            topic=req.topic,
            max_results=req.max_results
        )
    except RuntimeError as e:
        raise HTTPException(status_code=502, detail=str(e))

@router.post("/image", response_model=SearchResponse)
async def image_search(req: ImageSearchRequest):
    """以图搜图"""
    try:
        return await image_search_chain.search(
            image_url=req.image_url,
            description=req.description
        )
    except RuntimeError as e:
        raise HTTPException(status_code=502, detail=str(e))

@router.post("/fetch", response_model=SearchResponse)
async def fetch_url(req: FetchRequest):
    """网页抓取"""
    try:
        return await fetch_chain.fetch(url=req.url, mode=req.mode)
    except RuntimeError as e:
        raise HTTPException(status_code=502, detail=str(e))
```

### 7.3 健康检查

```python
# src/routes/health.py
from fastapi import APIRouter

router = APIRouter(tags=["health"])

@router.get("/health")
async def health():
    return {"status": "ok"}

@router.get("/ready")
async def ready():
    # 检查所有 Provider 可用性
    status = {}
    for name, provider in providers.items():
        try:
            ok = await provider.health_check()
            status[name] = "ok" if ok else "degraded"
        except Exception:
            status[name] = "down"
    return {"status": status}
```

### 7.4 完整 API 表

| 方法 | 路径 | 说明 |
|------|------|------|
| `POST` | `/api/v1/search/web` | 文本搜索 |
| `POST` | `/api/v1/search/image` | 以图搜图 |
| `POST` | `/api/v1/search/fetch` | 网页抓取 |
| `GET` | `/health` | 存活检查 |
| `GET` | `/ready` | Provider 就绪检查 |
| `GET` | `/metrics` | Prometheus 指标 |

---

## 9. 可观测性设计

### 9.1 structured logging

```python
# src/observability.py
import structlog

def setup_logging():
    structlog.configure(
        processors=[
            structlog.stdlib.filter_by_level,
            structlog.stdlib.add_logger_name,
            structlog.stdlib.add_log_level,
            structlog.stdlib.PositionalArgumentsFormatter(),
            structlog.processors.TimeStamper(fmt="iso"),
            structlog.processors.StackInfoRenderer(),
            structlog.processors.format_exc_info,
            structlog.processors.UnicodeDecoder(),
            structlog.processors.JSONRenderer(),  # 生产用 JSON
        ],
        context_class=dict,
        logger_factory=structlog.stdlib.LoggerFactory(),
        wrapper_class=structlog.stdlib.BoundLogger,
        cache_logger_on_first_use=True,
    )
```

### 9.2 Metrics

```python
# src/observability.py (续)
from prometheus_fastapi_instrumentator import Instrumentator
from prometheus_client import Counter, Histogram

# 自动 HTTP 指标
def setup_metrics(app):
    Instrumentator().instrument(app).expose(app)

# 业务指标
search_requests = Counter(
    "gateway_search_requests_total",
    "Total search requests",
    ["provider", "status"]  # status: success / timeout / error
)

search_latency = Histogram(
    "gateway_search_latency_seconds",
    "Search latency in seconds",
    ["provider"]
)

provider_fallback = Counter(
    "gateway_provider_fallback_total",
    "Provider fallback events",
    ["from_provider", "to_provider"]
)
```

### 9.3 OpenTelemetry

```python
# src/observability.py (续)
from opentelemetry import trace
from opentelemetry.sdk.trace import TracerProvider
from opentelemetry.sdk.trace.export import BatchSpanProcessor
from opentelemetry.exporter.otlp.proto.http.trace_exporter import OTLPSpanExporter
from opentelemetry.instrumentation.fastapi import FastAPIInstrumentor

def setup_tracing(app):
    provider = TracerProvider()
    processor = BatchSpanProcessor(OTLPSpanExporter())
    provider.add_span_processor(processor)
    trace.set_tracer_provider(provider)
    FastAPIInstrumentor.instrument_app(app)

# Provider 内 LLM 调用记录
tracer = trace.get_tracer(__name__)

def record_llm_span(provider_name: str, model: str,
                    input_tokens: int, output_tokens: int):
    with tracer.start_as_current_span("llm.call") as span:
        span.set_attribute("gen_ai.system", provider_name)
        span.set_attribute("gen_ai.request.model", model)
        span.set_attribute("gen_ai.usage.input_tokens", input_tokens)
        span.set_attribute("gen_ai.usage.output_tokens", output_tokens)
```

### 9.4 main.py 集成

```python
# src/main.py
from contextlib import asynccontextmanager
from fastapi import FastAPI
from src.observability import setup_logging, setup_metrics, setup_tracing
from src.routes import search, health

@asynccontextmanager
async def lifespan(app: FastAPI):
    setup_logging()
    yield

app = FastAPI(
    title="crispix-tool",
    version="0.1.0",
    lifespan=lifespan,
)

setup_metrics(app)
setup_tracing(app)

app.include_router(health.router)
app.include_router(search.router)
```

---

## 10. 配置管理

### 10.1 Settings

```python
# src/config.py
from pydantic_settings import BaseSettings, SettingsConfigDict

class Settings(BaseSettings):
    model_config = SettingsConfigDict(
        env_file=".env",
        env_file_encoding="utf-8",
        extra="ignore"
    )

    # 火山方舟
    volcengine_api_key: str = ""
    volcengine_base_url: str = "https://ark.cn-beijing.volces.com/api/v3"
    volcengine_model: str = "doubao-seed-2-1-pro"

    # 阿里百炼
    aliyun_api_key: str = ""
    aliyun_workspace_id: str = ""
    aliyun_model: str = "qwen3.7-plus"

    # Firecrawl
    firecrawl_api_key: str = ""

    # Tavily
    tavily_api_key: str = ""

    # 缓存
    cache_maxsize: int = 2000
    cache_ttl_seconds: int = 300

    # 搜索限制
    search_max_per_session: int = 5
    fetch_max_per_session: int = 3

    # OTel
    otel_exporter_endpoint: str = "http://localhost:4318/v1/traces"

settings = Settings()
```

### 10.2 .env.example

```bash
# 火山方舟
VOLCENGINE_API_KEY=your-key
VOLCENGINE_BASE_URL=https://ark.cn-beijing.volces.com/api/v3
VOLCENGINE_MODEL=doubao-seed-2-1-pro

# 阿里百炼
ALIYUN_API_KEY=your-key
ALIYUN_WORKSPACE_ID=your-workspace
ALIYUN_MODEL=qwen3.7-plus

# Firecrawl
FIRECRAWL_API_KEY=fc-your-key

# Tavily
TAVILY_API_KEY=tvly-your-key

# OTel
OTEL_EXPORTER_ENDPOINT=http://localhost:4318/v1/traces
```

---

## 11. 部署与运维

### 11.1 Dockerfile

```dockerfile
FROM python:3.12-slim

WORKDIR /app

COPY pyproject.toml .
RUN pip install --no-cache-dir .

COPY src/ src/

EXPOSE 8000

CMD ["uvicorn", "src.main:app", "--host", "0.0.0.0", "--port", "8000"]
```

### 11.2 启动命令

```bash
# 开发
uvicorn src.main:app --reload --port 8000

# 生产
uvicorn src.main:app \
  --host 0.0.0.0 --port 8000 \
  --workers 2 \
  --loop uvloop \
  --timeout-graceful-shutdown 30 \
  --limit-max-requests 10000
```

### 11.3 指标含义

| 指标 | 类型 | 说明 |
|------|------|------|
| `gateway_search_requests_total` | Counter | 按 provider + status 分组 |
| `gateway_search_latency_seconds` | Histogram | 按 provider 分组的延迟分布 |
| `gateway_provider_fallback_total` | Counter | 降级事件计数 |
| `http_requests_total` | Counter | FastAPI 自动采集 |
| `http_request_duration_seconds` | Histogram | FastAPI 自动采集 |

---

## 12. 开发指南

### 12.1 本地启动

```bash
python -m venv .venv
source .venv/bin/activate       # Windows: .venv\Scripts\activate
pip install -e .
cp .env.example .env
# 编辑 .env 填入真实 API Key
uvicorn src.main:app --reload
```

### 12.2 添加新 Provider

1. 在 `src/providers/` 下新建文件，实现 `SearchProvider` 基类
2. 在 `src/chains/` 的对应链中注册新 Provider
3. 运行 `GET /ready` 确认新 Provider 健康检查通过

### 12.3 pyproject.toml

```toml
[project]
name = "crispix-tool"
version = "0.1.0"
requires-python = ">=3.12"
dependencies = [
    "fastapi>=0.115",
    "uvicorn[standard]>=0.30",
    "pydantic>=2.0",
    "pydantic-settings>=2.0",
    "openai>=1.50",
    "firecrawl-py>=2.0",
    "tavily-python>=0.5",
    "structlog>=24.0",
    "prometheus-fastapi-instrumentator>=7.0",
    "opentelemetry-api>=1.27",
    "opentelemetry-sdk>=1.27",
    "opentelemetry-instrumentation-fastapi>=0.48b0",
    "opentelemetry-exporter-otlp>=1.27",
    "opentelemetry-semantic-conventions-ai>=0.4",
    "cachetools>=5.0",
    "pyyaml>=6.0",
    "uvloop>=0.19",
    "httpx>=0.27",
]

[project.optional-dependencies]
dev = [
    "pytest>=8.0",
    "pytest-asyncio>=0.24",
    "httpx>=0.27",
]

[build-system]
requires = ["setuptools>=75.0"]
build-backend = "setuptools.build_meta"
```
