"""
网页抓取降级链 —— Firecrawl → httpx 兜底。

核心策略：
1. 遍历 Provider 列表（当前仅 Firecrawl）
   - 根据 mode 选择调用 scrape() / scrape_branding() / search()
   - 任一 Provider 返回结果 → 停止，返回

2. 全部失败 → httpx 兜底
   - 直接用 httpx 发起 HTTP GET 请求
   - 返回原始 HTML 文本（截断至 5000 字符）

3. httpx 也失败 → 返回空结果（不抛异常）

与文本搜索链的差异：抓取的 mode 分发（markdown / branding）是真实的业务
差异，保留在链内；通用能力（响应构造 / 日志限流 / 兜底响应）复用 BaseChain。
"""

import asyncio
import time
import structlog
import httpx
from src.config.cache import cache
from src.providers.base import SearchProvider, SearchResponse, SearchResult
from src.providers.firecrawl import FirecrawlProvider
from src.chains.base import BaseChain, log_throttled

logger = structlog.get_logger(__name__)


class FetchChain(BaseChain):
    """
    网页抓取降级链。

    构造函数：
    - providers: [(provider, timeout), ...] 列表
      当前仅包含 Firecrawl
    """

    def __init__(self, providers: list[tuple[SearchProvider, float]]):
        super().__init__(providers=providers)
        logger.info(
            "fetch.chain.initialized",
            providers=[(p.name, t) for p, t in providers],
        )

    async def fetch(
        self,
        url: str,
        mode: str = "markdown",
    ) -> SearchResponse:
        """
        抓取网页内容。

        参数：
        - url: 目标网页 URL
        - mode: 抓取模式
          - 'markdown': 返回 Markdown 正文
          - 'branding': 返回品牌设计参数（颜色、字体、Logo）
          - 'brief': 返回简短摘要

        返回：
        - SearchResponse: 抓取结果 + 元数据
        """

        cache_key = f"fetch:{url}:{mode}"
        if cache_key in cache:
            logger.debug("fetch.cache_hit", url=url[:100])
            return cache[cache_key]

        logger.info(
            "fetch.start",
            url=url[:100],
            mode=mode,
        )

        t0 = time.monotonic()
        fallback_triggered = False

        # 遍历 Provider 列表
        for provider, timeout in self._providers:
            try:
                # branding 模式：提取品牌设计参数
                if mode == "branding" and isinstance(provider, FirecrawlProvider):
                    branding = await asyncio.wait_for(
                        provider.scrape_branding(url), timeout=timeout,
                    )
                    logger.info(
                        "fetch.branding.done",
                        url=url[:100],
                        has_branding=branding is not None,
                    )
                    resp = self._build_response(
                        [SearchResult(
                            title=url, url=url,
                            snippet=str(branding or ""),
                            source=provider.name,
                        )],
                        provider.name, fallback_triggered, t0,
                    )
                    cache[cache_key] = resp
                    return resp

                # Firecrawl: markdown 正文抓取
                if isinstance(provider, FirecrawlProvider):
                    result = await asyncio.wait_for(
                        provider.scrape(url), timeout=timeout,
                    )
                    content = result.get("markdown", "")[:5000] if result else ""
                    title = result.get("metadata", {}).get("title", url) if result else url
                    logger.info(
                        "fetch.markdown.done",
                        url=url[:100],
                        content_length=len(content),
                    )
                    resp = self._build_response(
                        [SearchResult(
                            title=title, url=url,
                            snippet=content, source=provider.name,
                        )],
                        provider.name, fallback_triggered, t0,
                    )
                    cache[cache_key] = resp
                    return resp

                # 其他 Provider：使用基类 search 方法
                results = await asyncio.wait_for(
                    provider.search(url), timeout=timeout,
                )
                if results:
                    logger.info(
                        "fetch.provider.done",
                        provider=provider.name,
                        result_count=len(results),
                    )
                    resp = self._build_response(
                        results, provider.name, fallback_triggered, t0,
                    )
                    cache[cache_key] = resp
                    return resp

            except asyncio.TimeoutError:
                log_throttled("warning", provider.name, asyncio.TimeoutError)
                logger.warning(
                    "fetch.provider.timeout",
                    provider=provider.name,
                    timeout=timeout,
                )
                fallback_triggered = True
            except Exception as e:
                log_throttled("error", provider.name, type(e))
                logger.error(
                    "fetch.provider.failed",
                    provider=provider.name,
                    error=type(e).__name__,
                    error_detail=str(e)[:200],
                )
                fallback_triggered = True

        # =========================================================================
        # httpx 兜底 —— 直接 HTTP GET 请求
        # =========================================================================
        # 当所有 Provider 都失败时，用 httpx 做最后的抓取尝试
        # 返回原始 HTML 文本（截断至 5000 字符）
        # =========================================================================

        logger.info("fetch.httpx_fallback.start", url=url[:100])
        try:
            async with httpx.AsyncClient(timeout=15.0) as client:
                r = await client.get(url, follow_redirects=True)
                r.raise_for_status()
            logger.info(
                "fetch.httpx_fallback.success",
                url=url[:100],
                content_length=len(r.text[:5000]),
            )
            resp = self._build_response(
                [SearchResult(
                    title=url, url=url,
                    snippet=r.text[:5000], source="httpx",
                )],
                "httpx", True, t0,
            )
            cache[cache_key] = resp
            return resp
        except Exception as e:
            log_throttled("error", "httpx", type(e))
            logger.error(
                "fetch.httpx_fallback.failed",
                url=url[:100],
                error=type(e).__name__,
                error_detail=str(e)[:200],
            )

        # 全部失败
        logger.error(
            "fetch.all_providers_failed",
            url=url[:100],
            total_latency_ms=round((time.monotonic() - t0) * 1000, 1),
        )
        return self._all_failed_response(t0)
