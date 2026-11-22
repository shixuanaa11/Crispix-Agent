"""
降级链基类 —— 提供缓存命中、Provider 遍历、异常分类、重试和日志限流等通用能力。

核心设计：
1. 异常分类：RETRYABLE / FATAL，不同异常不同处理策略
2. _try_with_retry：最多 2 次尝试，指数退避
3. log_throttled：相同错误 5s 内只打一条日志，避免日志轰炸
4. _build_response：统一构造 SearchResponse
"""

import asyncio
import time
from collections import defaultdict
import httpx
from openai import AuthenticationError, PermissionDeniedError
import structlog
from src.config.cache import cache
from src.providers.base import SearchProvider, SearchResponse

logger = structlog.get_logger(__name__)

# ==============================================================================
# 异常分类常量
# ==============================================================================

# 可重试异常 —— 网络抖动导致，重试 1 次可能恢复
RETRYABLE = (httpx.ConnectTimeout, httpx.RemoteProtocolError)

# 致命异常 —— 配置/权限问题，重试和降级都无效，直接抛出
FATAL = (AuthenticationError, PermissionDeniedError)

# ==============================================================================
# 日志限流
# ==============================================================================

# 每个 Provider+Error 组合的最后一次日志时间
_error_throttle: dict[str, float] = defaultdict(float)


def log_throttled(level: str, provider: str, error: type, interval: float = 5.0):
    """
    限流日志 —— 相同 Provider+Error 在 interval 秒内只打一条。

    场景：Provider 故障时，每个请求都会触发错误，若不加限流会导致日志爆炸。
    5 秒内同一错误只记录一次，运维可通过告警频率判断故障持续时间。

    参数：
    - level: 日志级别 ('warning' / 'error')
    - provider: Provider 名称
    - error: 异常类型
    - interval: 限流间隔（秒），默认 5.0
    """
    key = f"{provider}:{error.__name__}"
    now = time.monotonic()
    if now - _error_throttle[key] > interval:
        _error_throttle[key] = now
        getattr(logger, level)(
            "chain.provider_error",
            provider=provider,
            error=error.__name__,
        )


# ==============================================================================
# BaseChain
# ==============================================================================

class BaseChain:
    """
    降级链基类。

    提供：
    - _build_response: 构造 SearchResponse
    - _try_with_retry: 带重试的 Provider 调用
    - _try_once: 单次 Provider 调用（超时由外层控制）
    - _run_with_fallback: 遍历 Provider 列表，失败自动降级
    """

    # 链级总超时（秒），应与 TimeoutMiddleware 保持一致
    # 阿里云/火山方舟为模型+工具调用，实测 30-60s，预留 120s 裕量
    CHAIN_TOTAL_TIMEOUT = 120.0

    def __init__(self, providers: list[tuple[SearchProvider, float]]):
        """
        参数：
        - providers: [(provider, timeout), ...] 列表
          timeout 是单个 Provider 的最大等待时间（秒）
        """
        self._providers = providers
        logger.info(
            "chain.providers_initialized",
            providers=[(p.name, t) for p, t in providers],
            chain_total_timeout=self.CHAIN_TOTAL_TIMEOUT,
        )

    def _build_response(
        self,
        results: list,
        provider_name: str,
        fallback: bool,
        t0: float,
        model_reply: str = "",
    ) -> SearchResponse:
        """
        构造统一的 SearchResponse。

        参数：
        - results: SearchResult 列表
        - provider_name: 实际返回结果的 Provider 名称
        - fallback: 是否触发了降级
        - t0: 开始时间（time.monotonic()），用于计算耗时
        - model_reply: 模型对搜索结果的推荐文本（仅阿里云百炼图片搜索提供）
        """
        return SearchResponse(
            results=results,
            provider_used=provider_name,
            fallback_triggered=fallback,
            latency_ms=round((time.monotonic() - t0) * 1000, 1),
            model_reply=model_reply,
        )

    async def _try_with_retry(
        self,
        provider: SearchProvider,
        query: str,
        max_results: int,
        max_attempts: int = 2,
    ) -> list:
        """
        带重试的 Provider 调用。

        重试策略：
        - RETRYABLE（ConnectTimeout 等）: 重试，指数退避 1s → 2s
        - FATAL（AuthError 等）: 不重试，直接抛出
        - TimeoutError: 重试 1 次
        - 其他异常: 不重试，直接抛出
        - CancelledError: 不重试，直接抛出（上游取消）

        参数：
        - provider: Provider 实例
        - query: 搜索关键词
        - max_results: 最大返回条数
        - max_attempts: 最大尝试次数（默认 2）
        """
        for attempt in range(max_attempts):
            try:
                return await self._try_once(provider, query, max_results)

            except FATAL as e:
                # 认证/权限错误，重试和降级都无效，直接抛出
                log_throttled("error", provider.name, type(e))
                raise

            except asyncio.CancelledError:
                # 上游取消，清理后直接抛出
                raise

            except RETRYABLE as e:
                if attempt < max_attempts - 1:
                    log_throttled("warning", provider.name, type(e))
                    await asyncio.sleep(1.0 * (attempt + 1))  # 指数退避
                    continue
                raise

            except asyncio.TimeoutError:
                if attempt < max_attempts - 1:
                    logger.warning(
                        "chain.timeout_retry",
                        provider=provider.name,
                        attempt=attempt + 1,
                    )
                    continue
                raise

            except Exception as e:
                # 其余错误不重试，记录日志后直接降级到下一个 Provider
                logger.error(
                    "chain.unknown_error",
                    provider=provider.name,
                    error=type(e).__name__,
                    error_detail=str(e)[:200],
                )
                raise

    async def _try_once(
        self,
        provider: SearchProvider,
        query: str,
        max_results: int,
    ) -> list:
        """
        单次 Provider 调用。超时由外层 asyncio.wait_for 统一控制。

        统一走 provider.search_web()（联网搜索语义）；语义特殊的 Provider
        通过覆写 search_web() 收敛，链层无需 isinstance 分叉。
        """
        return await provider.search_web(query, max_results)

    def _all_failed_response(self, t0: float) -> SearchResponse:
        """全部 Provider 失败后的兜底响应（统一入口，消除各链重复尾块）"""
        return SearchResponse(
            results=[],
            provider_used="none",
            fallback_triggered=True,
            latency_ms=round((time.monotonic() - t0) * 1000, 1),
        )

    async def _run_with_fallback(
        self,
        cache_key: str,
        query: str,
        max_results: int,
    ) -> SearchResponse:
        """
        遍历 Provider 列表，失败自动降级。

        流程：
        1. 检查缓存，命中直接返回
        2. 遍历 self._providers，每个 Provider 带重试
        3. 任一 Provider 返回结果 → 停止，返回
        4. 全部失败 → 返回空结果（不抛异常）

        参数：
        - cache_key: 缓存键
        - query: 搜索关键词
        - max_results: 最大返回条数
        """
        # 1. 缓存命中
        if cache_key in cache:
            logger.debug("chain.cache_hit", cache_key=cache_key[:50])
            return cache[cache_key]

        logger.info("chain.cache_miss", cache_key=cache_key[:50])

        t0 = time.monotonic()
        fallback_triggered = False

        # 2. 遍历 Provider 列表
        for provider, _timeout in self._providers:
            try:
                results = await asyncio.wait_for(
                    self._try_with_retry(provider, query, max_results),
                    timeout=_timeout,
                )
                if results:
                    logger.info(
                        "chain.success",
                        provider=provider.name,
                        result_count=len(results),
                    )
                    resp = self._build_response(
                        results, provider.name, fallback_triggered, t0,
                    )
                    cache[cache_key] = resp
                    return resp

                logger.info(
                    "chain.empty_results",
                    provider=provider.name,
                    query=query[:100],
                )
                return self._build_response(
                    [], provider.name, fallback_triggered, t0,
                )

            except asyncio.TimeoutError:
                log_throttled("warning", provider.name, asyncio.TimeoutError)
                fallback_triggered = True
            except FATAL:
                # 致命错误直接抛出，不做降级
                raise
            except Exception as e:
                log_throttled("error", provider.name, type(e))
                fallback_triggered = True

        # 3. 全部失败
        logger.error("chain.all_providers_failed", query=query[:100])
        return self._all_failed_response(t0)