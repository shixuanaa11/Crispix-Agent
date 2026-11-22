"""
Tavily Provider —— 英文搜索兜底。

基于 tavily-python SDK 进行英文互联网搜索。
Tavily SDK 是同步的，使用 run_in_executor 包装为异步调用。

定位：作为火山方舟和阿里云的兜底 Provider，提供英文搜索能力。
"""

import asyncio
import structlog
from tavily import TavilyClient
from src.providers.base import SearchProvider, SearchResult

logger = structlog.get_logger(__name__)


class TavilyProvider(SearchProvider):
    """
    Tavily 英文搜索 Provider。

    使用 TavilyClient 进行互联网搜索，返回标题、URL、摘要和相关性分数。
    支持 basic（快速）和 advanced（深度）两种搜索模式。
    """

    def __init__(self, api_key: str, search_depth: str = "basic"):
        self.client = TavilyClient(api_key=api_key)
        self._api_key = api_key
        self._search_depth = search_depth
        logger.info(
            "tavily.provider.initialized",
            api_key_configured=bool(api_key),
            search_depth=search_depth,
        )

    @property
    def name(self) -> str:
        return "tavily"

    async def search(self, query: str, max_results: int = 5) -> list[SearchResult]:
        """
        执行 Tavily 搜索。

        参数：
        - query: 搜索关键词
        - max_results: 最大返回条数

        返回：
        - list[SearchResult]: 统一格式的搜索结果（含 score 字段）
        """
        logger.info(
            "tavily.search.start",
            query=query[:100],
            max_results=max_results,
        )

        try:
            loop = asyncio.get_event_loop()
            response = await loop.run_in_executor(
                None,
                lambda: self.client.search(
                    query=query,
                    max_results=max_results,
                    search_depth=self._search_depth,
                ),
            )

            results = []
            for r in response.get("results", []):
                results.append(SearchResult(
                    title=r.get("title", ""),
                    url=r.get("url", ""),
                    snippet=r.get("content", ""),
                    source="tavily",
                    score=r.get("score"),   # Tavily 返回相关性分数
                ))

            if not results:
                logger.warning(
                    "tavily.search.empty",
                    query=query[:100],
                )

            logger.info(
                "tavily.search.done",
                query=query[:100],
                result_count=len(results),
            )
            return results

        except Exception as e:
            logger.error(
                "tavily.search.failed",
                query=query[:100],
                error=type(e).__name__,
                error_detail=str(e)[:200],
            )
            raise

    async def health_check(self) -> bool:
        """检查 API Key 是否已配置"""
        return bool(self._api_key)