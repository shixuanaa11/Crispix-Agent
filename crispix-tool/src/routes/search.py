"""
搜索路由 —— 对外暴露 REST API 端点。

端点：
- POST /api/v1/search/web          → 文本搜索（Tavily 主 + Firecrawl 降级）
- POST /api/v1/search/image        → 以图搜图
- POST /api/v1/search/text-to-image → 文搜图（根据文字描述搜索图片）
- POST /api/v1/search/fetch        → 网页抓取

所有端点返回统一格式的 SearchResponse，全失败时返回空结果而不是 502。
"""

import structlog
from fastapi import APIRouter, Depends
from src.models.requests import WebSearchRequest, ImageSearchRequest, FetchRequest, TextToImageSearchRequest
from src.models.responses import SearchResponse
from src.chains.web_search import WebSearchChain
from src.chains.image_search import ImageSearchChain
from src.chains.text_to_image_search import TextToImageSearchChain
from src.chains.fetch import FetchChain
from src.dependencies import (
    get_web_search_chain,
    get_image_search_chain,
    get_text_to_image_search_chain,
    get_fetch_chain,
)

logger = structlog.get_logger(__name__)

router = APIRouter(prefix="/api/v1/search", tags=["search"])


# ---------------------------------------------------------------------------
# POST /api/v1/search/web
# ---------------------------------------------------------------------------

@router.post("/web", response_model=SearchResponse)
async def web_search(
    req: WebSearchRequest,
    chain: WebSearchChain = Depends(get_web_search_chain),
):
    """
    文本搜索 —— Tavily 主 + Firecrawl 降级。

    流程：
    1. Tavily 优先搜索（专为 AI Agent 设计，返回 title + url + snippet + score）
    2. Tavily 失败 → Firecrawl Search API 降级（返回 title + url + description）
    3. 全部失败 → 返回空结果（不抛异常）

    请求体示例：
    {"query": "Python FastAPI best practices", "max_results": 5}
    """
    logger.info(
        "route.web_search.request",
        query=req.query[:100],
        max_results=req.max_results,
    )

    result = await chain.search(
        query=req.query,
        max_results=req.max_results,
    )

    logger.info(
        "route.web_search.response",
        provider_used=result.provider_used,
        result_count=len(result.results),
        fallback=result.fallback_triggered,
        latency_ms=result.latency_ms,
    )
    return result


# ---------------------------------------------------------------------------
# POST /api/v1/search/image
# ---------------------------------------------------------------------------

@router.post("/image", response_model=SearchResponse)
async def image_search(
    req: ImageSearchRequest,
    chain: ImageSearchChain = Depends(get_image_search_chain),
):
    """
    以图搜图。

    流程：
    1. 阿里云百炼使用 image_search 工具搜索视觉相似图片
    2. 失败 → 返回空结果

    请求体示例：
    {"image_url": "https://example.com/photo.jpg", "description": "找相似风格的设计"}
    """
    logger.info(
        "route.image_search.request",
        image_url=req.image_url[:100],
        description=req.description[:50],
    )

    result = await chain.search(
        image_url=req.image_url,
        description=req.description,
    )

    logger.info(
        "route.image_search.response",
        provider_used=result.provider_used,
        result_count=len(result.results),
        fallback=result.fallback_triggered,
        latency_ms=result.latency_ms,
    )
    return result


# ---------------------------------------------------------------------------
# POST /api/v1/search/text-to-image
# ---------------------------------------------------------------------------

@router.post("/text-to-image", response_model=SearchResponse)
async def text_to_image_search(
    req: TextToImageSearchRequest,
    chain: TextToImageSearchChain = Depends(get_text_to_image_search_chain),
):
    """
    文搜图 —— 根据文字描述搜索图片。

    流程：
    1. 阿里云百炼使用 web_search_image 工具，根据文字描述搜索互联网图片
    2. 失败 → 返回空结果

    请求体示例：
    {"query": "适合做 PPT 封面的科技感背景图", "max_results": 5}
    """
    logger.info(
        "route.text_to_image_search.request",
        query=req.query[:100],
        max_results=req.max_results,
    )

    result = await chain.search(
        query=req.query,
        max_results=req.max_results,
    )

    logger.info(
        "route.text_to_image_search.response",
        provider_used=result.provider_used,
        result_count=len(result.results),
        fallback=result.fallback_triggered,
        latency_ms=result.latency_ms,
    )
    return result


# ---------------------------------------------------------------------------
# POST /api/v1/search/fetch
# ---------------------------------------------------------------------------

@router.post("/fetch", response_model=SearchResponse)
async def fetch_url(
    req: FetchRequest,
    chain: FetchChain = Depends(get_fetch_chain),
):
    """
    网页抓取。

    流程：
    1. Firecrawl 抓取网页 Markdown 正文 / Branding 参数
    2. Firecrawl 失败 → httpx 直接 HTTP GET 兜底
    3. 全部失败 → 返回空结果

    请求体示例：
    {"url": "https://example.com", "mode": "markdown"}
    """
    logger.info(
        "route.fetch.request",
        url=req.url[:100],
        mode=req.mode,
    )

    result = await chain.fetch(url=req.url, mode=req.mode)

    logger.info(
        "route.fetch.response",
        provider_used=result.provider_used,
        content_length=(
            len(result.results[0].snippet) if result.results else 0
        ),
        fallback=result.fallback_triggered,
        latency_ms=result.latency_ms,
    )
    return result