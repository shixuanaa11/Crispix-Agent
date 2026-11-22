"""
文搜图降级链 —— 顺序遍历 Provider 列表，失败自动降级。

核心策略：
- 顺序遍历 Provider 列表（当前仅有阿里云百炼文搜图）
- 任一 Provider 返回结果 → 停止，返回
- 全部失败 → 返回空结果（不抛异常）

与以图搜图（ImageSearchChain）的区别：
- 搜索方法签名不同：search(query: str) vs search(image_url: str, description: str)
- 使用 AliyunTextToImageSearchProvider 而非 AliyunImageSearchProvider

继承 BaseChain 的 _build_response 和 log_throttled 等通用能力。
"""

import asyncio
import time
import structlog
from src.config.cache import cache
from src.providers.base import SearchProvider, SearchResponse
from src.chains.base import BaseChain, log_throttled

logger = structlog.get_logger(__name__)


class TextToImageSearchChain(BaseChain):
    """
    文搜图降级链。

    构造函数：
    - providers: [(provider, timeout), ...] 列表
      当前仅包含阿里云百炼文搜图，未来可扩展其他文搜图 Provider
    """

    def __init__(self, providers: list[tuple[SearchProvider, float]]):
        super().__init__(providers)

    async def search(
        self,
        query: str,
        max_results: int = 10,
    ) -> SearchResponse:
        """
        执行文搜图。

        参数：
        - query: 搜索描述文本，例如 "适合做 PPT 封面的科技感背景图"
        - max_results: 最大返回条数

        返回：
        - SearchResponse: 搜索结果 + 元数据（provider_used / latency_ms 等）

        流程：
        1. 检查缓存
        2. 遍历 Provider 列表，每个 Provider 带超时保护
        3. 任一 Provider 返回结果 → 返回
        4. 全部失败 → 返回空结果
        """
        # 缓存键包含 query 和 max_results，不同参数不共享缓存
        cache_key = f"text_to_image:{query}:{max_results}"
        if cache_key in cache:
            logger.debug("text_to_image_search.cache_hit", query=query[:100])
            return cache[cache_key]

        logger.info(
            "text_to_image_search.start",
            query=query[:100],
            max_results=max_results,
        )

        t0 = time.monotonic()
        fallback_triggered = False

        # 遍历 Provider 列表
        for provider, timeout in self._providers:
            try:
                coro = provider.search(query, max_results)
                results = await asyncio.wait_for(coro, timeout=timeout)

                if results:
                    results_list, model_reply = results
                    logger.info(
                        "text_to_image_search.success",
                        provider=provider.name,
                        result_count=len(results_list),
                        model_reply_length=len(model_reply),
                    )
                    resp = self._build_response(
                        results_list, provider.name, fallback_triggered, t0,
                        model_reply=model_reply,
                    )
                    cache[cache_key] = resp
                    return resp

                logger.info(
                    "text_to_image_search.empty_results",
                    provider=provider.name,
                )
                return self._build_response(
                    [], provider.name, fallback_triggered, t0,
                )

            except asyncio.TimeoutError:
                log_throttled("warning", provider.name, asyncio.TimeoutError)
                logger.warning(
                    "text_to_image_search.provider.timeout",
                    provider=provider.name,
                    timeout=timeout,
                )
                fallback_triggered = True
            except Exception as e:
                log_throttled("error", provider.name, type(e))
                logger.error(
                    "text_to_image_search.provider.failed",
                    provider=provider.name,
                    error=type(e).__name__,
                    error_detail=str(e)[:200],
                )
                fallback_triggered = True

        # 全部失败
        logger.error(
            "text_to_image_search.all_providers_failed",
            query=query[:100],
            total_latency_ms=round((time.monotonic() - t0) * 1000, 1),
        )
        return self._all_failed_response(t0)