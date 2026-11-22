"""
Firecrawl Provider —— 网页抓取。

基于 firecrawl-py SDK 进行网页抓取和品牌参数提取。
Firecrawl SDK 是同步的，使用 run_in_executor 包装为异步调用。

核心方法：
- search(): 抓取网页 Markdown 正文（query 参数即 URL）
- scrape(): 返回完整抓取结果（供 chain 层使用）
- scrape_branding(): 提取品牌设计参数（颜色、字体、Logo）
"""

import warnings
# firecrawl 内部 Pydantic 字段名冲突警告，在 import 前过滤
warnings.filterwarnings(
    "ignore",
    message=r'Field name "json" in .* shadows an attribute in parent',
    module=r"firecrawl",
)

import asyncio
import structlog
from firecrawl import FirecrawlApp
from src.providers.base import SearchProvider, SearchResult

logger = structlog.get_logger(__name__)


class FirecrawlProvider(SearchProvider):
    """
    Firecrawl 网页抓取 Provider。

    使用 FirecrawlApp 进行网页抓取，支持 Markdown 正文和 Branding 参数提取。
    """

    def __init__(self, api_key: str):
        self.app = FirecrawlApp(api_key=api_key)
        logger.info(
            "firecrawl.provider.initialized",
            api_key_configured=bool(api_key),
        )

    @property
    def name(self) -> str:
        return "firecrawl"

    async def search_web(self, query: str, max_results: int = 5) -> list[SearchResult]:
        """
        联网搜索统一入口 —— 走 Firecrawl Search API。

        search() 在 Firecrawl 语义中是"抓取 URL"，联网搜索是 web_search()，
        因此覆写 search_web() 做语义统一，链层无需 isinstance 分叉。
        """
        return await self.web_search(query, max_results)

    async def search(self, query: str, max_results: int = 1) -> list[SearchResult]:
        """
        抓取网页内容（query 参数即 URL）。

        返回单条 SearchResult，包含页面标题和 Markdown 正文（截断至 2000 字符）。
        """
        logger.info("firecrawl.search.start", url=query[:100])

        try:
            loop = asyncio.get_event_loop()
            result = await loop.run_in_executor(
                None,
                lambda: self.app.scrape_url(query, params={
                    "formats": ["markdown"],
                    "onlyMainContent": True,    # 只抓取正文，忽略导航/广告
                }),
            )

            if not result:
                logger.warning("firecrawl.search.empty", url=query[:100])
                return []

            logger.info("firecrawl.search.done", url=query[:100])
            return [SearchResult(
                title=result.get("metadata", {}).get("title", query),
                url=query,
                snippet=result.get("markdown", "")[:2000],
                source="firecrawl",
            )]

        except Exception as e:
            logger.error(
                "firecrawl.search.failed",
                url=query[:100],
                error=type(e).__name__,
                error_detail=str(e)[:200],
            )
            raise

    async def web_search(self, query: str, max_results: int = 5) -> list[SearchResult]:
        """
        使用 Firecrawl Search API 进行联网搜索。

        返回结构化结果，每条包含 title / description / url。
        与 scrape 不同，此方法不需要传入 URL，而是传入搜索关键词。
        """
        logger.info(
            "firecrawl.web_search.start",
            query=query[:100],
            max_results=max_results,
        )

        try:
            loop = asyncio.get_event_loop()
            result = await loop.run_in_executor(
                None,
                lambda: self.app.search(query, params={
                    "limit": max_results,
                }),
            )

            if not result or not isinstance(result, dict):
                logger.warning("firecrawl.web_search.empty", query=query[:100])
                return []

            data_list = result.get("data", [])
            results = []
            for item in data_list:
                results.append(SearchResult(
                    title=item.get("title", ""),
                    url=item.get("url", ""),
                    snippet=item.get("description", ""),
                    source="firecrawl",
                ))

            logger.info(
                "firecrawl.web_search.done",
                query=query[:100],
                result_count=len(results),
            )
            return results

        except Exception as e:
            logger.error(
                "firecrawl.web_search.failed",
                query=query[:100],
                error=type(e).__name__,
                error_detail=str(e)[:200],
            )
            raise

    async def scrape(self, url: str) -> dict:
        """
        返回完整抓取结果（供 chain 层使用）。

        返回 Firecrawl 原始响应 dict，包含 metadata 和 markdown 字段。
        """
        logger.info("firecrawl.scrape.start", url=url[:100])
        try:
            loop = asyncio.get_event_loop()
            result = await loop.run_in_executor(
                None,
                lambda: self.app.scrape_url(url, params={
                    "formats": ["markdown"],
                    "onlyMainContent": True,
                }),
            )
            logger.info(
                "firecrawl.scrape.done",
                url=url[:100],
                content_length=len(result.get("markdown", "")) if result else 0,
            )
            return result
        except Exception as e:
            logger.error(
                "firecrawl.scrape.failed",
                url=url[:100],
                error=type(e).__name__,
                error_detail=str(e)[:200],
            )
            raise

    async def scrape_branding(self, url: str) -> dict | None:
        """
        提取品牌设计参数。

        返回 dict 包含 primaryColor、fonts、logo 等字段。
        如果抓取失败或页面无品牌信息，返回 None。
        """
        logger.info("firecrawl.branding.start", url=url[:100])
        try:
            loop = asyncio.get_event_loop()
            result = await loop.run_in_executor(
                None,
                lambda: self.app.scrape_url(url, params={"formats": ["branding"]}),
            )
            branding = result.get("branding") if result else None
            logger.info(
                "firecrawl.branding.done",
                url=url[:100],
                has_branding=branding is not None,
            )
            return branding
        except Exception as e:
            logger.error(
                "firecrawl.branding.failed",
                url=url[:100],
                error=type(e).__name__,
                error_detail=str(e)[:200],
            )
            raise

    async def health_check(self) -> bool:
        """检查 API Key 是否已配置"""
        return bool(self.app.api_key)