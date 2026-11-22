"""
以图搜图降级链 —— 顺序遍历 Provider 列表，失败自动降级。

核心策略：
- 顺序遍历 Provider 列表（当前仅有阿里云百炼）
- 任一 Provider 返回结果 → 停止，返回
- 全部失败 → 返回空结果（不抛异常）

继承 BaseChain 的 _build_response 和 log_throttled 等通用能力。
"""

import asyncio
import time
import structlog
from src.config.cache import cache
from src.providers.base import SearchProvider, SearchResponse
from src.providers.aliyun import AliyunImageSearchProvider
from src.chains.base import BaseChain, log_throttled

logger = structlog.get_logger(__name__)


class ImageSearchChain(BaseChain):
    """
    以图搜图降级链。

    构造函数：
    - providers: [(provider, timeout), ...] 列表
      当前仅包含阿里云百炼，未来可扩展其他以图搜图 Provider
    """

    def __init__(self, providers: list[tuple[SearchProvider, float]]):
        super().__init__(providers)

    async def search(
        self,
        image_url: str,
        description: str = "",
        max_results: int = 10,
    ) -> SearchResponse:
        """
        执行以图搜图。

        参数：
        - image_url: 图片公网 URL
        - description: 可选文字描述
        - max_results: 最大返回条数

        返回：
        - SearchResponse: 搜索结果 + 元数据
        """

        # 缓存键包含图片 URL 和描述，不同参数不共享缓存
        cache_key = f"image:{image_url}:{description}"
        if cache_key in cache:
            logger.debug("image_search.cache_hit", image_url=image_url[:100])
            return cache[cache_key]

        logger.info(
            "image_search.start",
            image_url=image_url[:100],
            description=description[:50],
        )

        t0 = time.monotonic()
        fallback_triggered = False

        # 遍历 Provider 列表
        for provider, timeout in self._providers:
            try:
                # AliyunImageSearchProvider 有专门的 search_by_url 方法
                # 其他 Provider 使用基类 search 方法
                if isinstance(provider, AliyunImageSearchProvider):
                    coro = provider.search_by_url(
                        image_url, description, max_results,
                    )
                else:
                    coro = provider.search(image_url, max_results)

                results = await asyncio.wait_for(coro, timeout=timeout)

                if results:
                    results_list, model_reply = results
                    logger.info(
                        "image_search.success",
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
                    "image_search.empty_results",
                    provider=provider.name,
                )
                return self._build_response(
                    [], provider.name, fallback_triggered, t0,
                )

            except asyncio.TimeoutError:
                log_throttled("warning", provider.name, asyncio.TimeoutError)
                logger.warning(
                    "image_search.provider.timeout",
                    provider=provider.name,
                    timeout=timeout,
                )
                fallback_triggered = True
            except Exception as e:
                log_throttled("error", provider.name, type(e))
                logger.error(
                    "image_search.provider.failed",
                    provider=provider.name,
                    error=type(e).__name__,
                    error_detail=str(e)[:200],
                )
                fallback_triggered = True

        # 全部失败
        logger.error(
            "image_search.all_providers_failed",
            image_url=image_url[:100],
            total_latency_ms=round((time.monotonic() - t0) * 1000, 1),
        )
        return self._all_failed_response(t0)