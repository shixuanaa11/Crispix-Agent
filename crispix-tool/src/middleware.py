"""
中间件模块 —— 请求处理管道。

请求经过的中间件顺序（栈式注册，先注册的后执行）：
  1. RequestIDMiddleware  → 生成 request_id，注入 structlog 上下文
  2. ExceptionMiddleware  → 兜底捕获未处理异常，统一 500 响应格式
  3. TimeoutMiddleware    → 请求级硬超时 150s，超时返回 504
  4. AccessLogMiddleware  → 记录每个请求的方法、路径、状态码、耗时
"""

import asyncio
import time
import uuid
from collections import defaultdict
import structlog
from fastapi import Request
from fastapi.responses import JSONResponse
from starlette.middleware.base import BaseHTTPMiddleware

logger = structlog.get_logger(__name__)


# ==============================================================================
# 1. RequestIDMiddleware —— 请求 ID 注入
# ==============================================================================

class RequestIDMiddleware(BaseHTTPMiddleware):
    """
    为每个 HTTP 请求生成唯一的 request_id。

    功能：
    1. 从请求头 X-Request-ID 读取（上游透传），没有则生成 UUID
    2. 注入到 request.state 和 structlog 上下文
    3. 在响应头中返回 X-Request-ID

    影响范围：后续所有日志的 request_id 字段都来自这里。
    """

    async def dispatch(self, request: Request, call_next):
        # 优先使用上游传入的 request_id，没有则生成新 UUID
        request_id = request.headers.get("X-Request-ID", str(uuid.uuid4()))

        # 注入到 request.state（供后续 middleware / route 读取）
        request.state.request_id = request_id

        # 注入到 structlog 上下文（后续所有日志自动带上 request_id）
        structlog.contextvars.bind_contextvars(request_id=request_id)

        logger.debug("middleware.request_id.assigned", request_id=request_id)

        response = await call_next(request)

        # 响应头透传 request_id，方便客户端追踪
        response.headers["X-Request-ID"] = request_id
        return response


# ==============================================================================
# 2. ExceptionMiddleware —— 异常兜底
# ==============================================================================

class ExceptionMiddleware(BaseHTTPMiddleware):
    """
    兜底捕获所有未处理的异常，返回统一 JSON 格式的 500 响应。

    安全考量：
    - 不泄露堆栈信息给客户端
    - 返回 request_id 方便排查
    - 记录完整异常到 structlog（含堆栈）
    """

    async def dispatch(self, request: Request, call_next):
        try:
            return await call_next(request)
        except Exception:
            # 记录完整异常信息（含堆栈），供运维排查
            logger.exception(
                "middleware.unhandled_error",
                path=request.url.path,
                method=request.method,
                request_id=getattr(request.state, "request_id", None),
            )
            return JSONResponse(
                status_code=500,
                content={
                    "error": "internal_error",
                    "request_id": getattr(request.state, "request_id", None),
                    "detail": "An unexpected error occurred",
                },
            )


# ==============================================================================
# 3. TimeoutMiddleware —— 请求超时控制
# ==============================================================================

class TimeoutMiddleware(BaseHTTPMiddleware):
    """
    请求级硬超时保护。

    超时预算：
    - 图片搜索实测约 54s（模型推理 + 网络搜索），预留 150s 裕量

    超时后返回 504，不再继续处理。
    """

    def __init__(self, app, timeout: float = 150.0):
        super().__init__(app)
        self.timeout = timeout

    async def dispatch(self, request: Request, call_next):
        try:
            return await asyncio.wait_for(
                call_next(request),
                timeout=self.timeout,
            )
        except asyncio.TimeoutError:
            logger.warning(
                "middleware.request_timeout",
                path=request.url.path,
                timeout=self.timeout,
                request_id=getattr(request.state, "request_id", None),
            )
            return JSONResponse(
                status_code=504,
                content={
                    "error": "upstream_timeout",
                    "detail": f"Request timed out after {self.timeout}s",
                },
            )


# ==============================================================================
# 4. AccessLogMiddleware —— 请求访问日志
# ==============================================================================

class AccessLogMiddleware(BaseHTTPMiddleware):
    """
    记录每个 HTTP 请求的访问日志。

    日志包含：
    - method / path / status_code: 请求信息
    - latency_ms: 请求耗时（毫秒）
    - request_id: 关联请求 ID

    排除 /health 和 /metrics 端点，避免噪音。
    """

    EXCLUDED_PATHS = {"/health", "/ready", "/metrics"}

    async def dispatch(self, request: Request, call_next):
        path = request.url.path
        start = time.monotonic()

        if path in self.EXCLUDED_PATHS:
            return await call_next(request)

        response = await call_next(request)
        latency_ms = round((time.monotonic() - start) * 1000, 1)

        logger.info(
            "middleware.access",
            method=request.method,
            path=path,
            status_code=response.status_code,
            latency_ms=latency_ms,
            request_id=getattr(request.state, "request_id", None),
        )
        return response