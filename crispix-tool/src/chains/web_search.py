"""
文本搜索降级链 —— Tavily 主 + Firecrawl 降级。

核心策略：
1. 降级逻辑全部由 BaseChain._run_with_fallback 提供（唯一实现）
2. 子类只声明 Provider 顺序与超时，search() 一行调用基类
3. 全部失败 → 返回空结果（不抛异常，让 Agent 继续推理）

超时预算：
  - Tavily:    10s（纯 API 调用，无 LLM 推理）
  - Firecrawl: 15s（含网页搜索 + 抓取）
"""

import structlog
from src.chains.base import BaseChain
from src.providers.base import SearchProvider, SearchResponse

logger = structlog.get_logger(__name__)


class WebSearchChain(BaseChain):
    """
    文本搜索降级链。

    Tavily 优先，Firecrawl 降级兜底。
    每个 Provider 配有独立的超时时间。
    """

    def __init__(self, providers: list[tuple]):
        """
        参数：
        - providers: [(provider, timeout_seconds), ...]
          按优先级从高到低排列。
        """
        super().__init__(providers=providers)
        logger.info(
            "web_search.chain.initialized",
            providers=[(p.name, t) for p, t in providers],
            chain_total_timeout=self.CHAIN_TOTAL_TIMEOUT,
        )

    async def search(
        self,
        query: str,
        max_results: int = 5,
    ) -> SearchResponse:
        """
        执行文本搜索（降级模式）。

        参数：
        - query: 搜索关键词
        - max_results: 最大返回条数

        返回：
        - SearchResponse: 搜索结果 + 元数据（title, url, snippet）

        说明：
        降级遍历、缓存、超时预算、异常分类全部由
        BaseChain._run_with_fallback 承担，此处只传参。
        """
        cache_key = f"web:{query}:{max_results}"
        return await self._run_with_fallback(cache_key, query, max_results)
