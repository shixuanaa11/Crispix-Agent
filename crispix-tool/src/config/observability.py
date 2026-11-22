"""
可观测性（Observability）初始化模块。

三大支柱：
1. structlog —— 结构化日志（JSON 格式，按 trace_id / provider / latency 检索）
2. Prometheus —— 自动 HTTP 指标 + 业务自定义 Counter/Histogram
3. OpenTelemetry —— 分布式链路追踪，trace_id 跨 Crispix → Gateway → Provider 透传

使用方式：
    from src.config.observability import search_requests, search_latency
    search_requests.labels(provider="volcengine", status="success").inc()
"""

import structlog
from prometheus_fastapi_instrumentator import Instrumentator
from prometheus_client import Counter, Histogram
from opentelemetry import trace
from opentelemetry.sdk.trace import TracerProvider
from opentelemetry.sdk.trace.export import BatchSpanProcessor
from opentelemetry.exporter.otlp.proto.http.trace_exporter import OTLPSpanExporter
from opentelemetry.instrumentation.fastapi import FastAPIInstrumentor


# ==============================================================================
# 1. 结构化日志（structlog）
# ==============================================================================

def setup_logging():
    """
    配置 structlog 为 JSON 渲染器（生产环境）或 Console 渲染器（开发环境）。

    通过 LOG_LEVEL 环境变量控制日志级别，默认 INFO。
    通过 LOG_FORMAT 环境变量控制输出格式：
    - "console"（默认，开发环境）：彩色控制台输出，便于阅读
    - "json"（生产环境）：JSON 格式，便于日志采集系统解析

    日志格式示例（JSON）：
    {"event": "search.timeout", "provider": "volcengine", "query": "hello",
     "request_id": "abc-123", "timestamp": "2026-06-25T10:00:00.000Z",
     "level": "warning", "logger": "src.chains.web_search"}

    所有 chain 和 provider 的日志都会自动带上 request_id（由 RequestIDMiddleware 注入）。
    """
    import os
    import logging

    log_format = os.getenv("LOG_FORMAT", "console")
    log_level = os.getenv("LOG_LEVEL", "INFO").upper()

    # 共享处理器列表
    shared_processors = [
        structlog.stdlib.filter_by_level,          # 按级别过滤
        structlog.stdlib.add_logger_name,          # 添加 logger 名
        structlog.stdlib.add_log_level,            # 添加日志级别
        structlog.stdlib.PositionalArgumentsFormatter(),
        structlog.processors.TimeStamper(fmt="iso"),  # ISO 时间戳
        structlog.processors.StackInfoRenderer(),
        structlog.processors.format_exc_info,      # 格式化异常堆栈
        structlog.processors.UnicodeDecoder(),
    ]

    if log_format == "json":
        processors = shared_processors + [
            structlog.processors.JSONRenderer(),       # 输出 JSON（生产环境）
        ]
    else:
        processors = shared_processors + [
            structlog.dev.ConsoleRenderer(),           # 彩色控制台（开发环境）
        ]

    structlog.configure(
        processors=processors,
        context_class=dict,
        logger_factory=structlog.stdlib.LoggerFactory(),
        wrapper_class=structlog.stdlib.BoundLogger,
        cache_logger_on_first_use=True,
    )

    # 同步标准库 logging 级别
    logging.basicConfig(
        format="%(message)s",
        level=getattr(logging, log_level, logging.INFO),
    )


# ==============================================================================
# 2. Prometheus Metrics
# ==============================================================================

def setup_metrics(app):
    """
    为 FastAPI app 开启 Prometheus 指标采集。

    自动采集：
    - http_requests_total（按 method / path / status 分组）
    - http_request_duration_seconds（Histogram）

    在 /metrics 端点暴露。
    """
    Instrumentator().instrument(app).expose(app)


# ---------------------------------------------------------------------------
# 业务自定义指标
# ---------------------------------------------------------------------------

search_requests = Counter(
    "gateway_search_requests_total",
    "Total search requests",
    ["provider", "status"],  # status: success / timeout / error
    """
    使用示例：
    search_requests.labels(provider="volcengine", status="success").inc()
    search_requests.labels(provider="tavily", status="timeout").inc()
    """,
)

search_latency = Histogram(
    "gateway_search_latency_seconds",
    "Search latency in seconds",
    ["provider"],
    """
    使用示例：
    search_latency.labels(provider="volcengine").observe(1.23)
    """,
)

provider_fallback = Counter(
    "gateway_provider_fallback_total",
    "Provider fallback events",
    ["from_provider", "to_provider"],
    """
    使用示例：
    provider_fallback.labels(from_provider="volcengine", to_provider="tavily").inc()
    """,
)

# Sandbox 指标
sandbox_requests = Counter(
    "gateway_sandbox_requests_total",
    "Total sandbox requests",
    ["operation", "status"],  # operation: bash_exec / file_read / file_write / ...
                              # status: success / error
    """
    使用示例：
    sandbox_requests.labels(operation="bash_exec", status="success").inc()
    """,
)

sandbox_active_sessions = Counter(
    "gateway_sandbox_active_sessions_total",
    "Total sandbox sessions created",
    [],
    """
    每次 get_or_create_sandbox 创建新沙箱时 inc。
    """,
)

sandbox_cleanup_total = Counter(
    "gateway_sandbox_cleanup_total",
    "Total sandbox cleanup events",
    ["status"],  # status: success / error
    """
    使用示例：
    sandbox_cleanup_total.labels(status="success").inc()
    """,
)


# ==============================================================================
# 3. OpenTelemetry 链路追踪
# ==============================================================================

def setup_tracing(app):
    """
    为 FastAPI app 开启 OpenTelemetry 链路追踪。

    自动为每个 HTTP 请求创建 span，trace_id 自动透传到下游 Provider 调用。
    """
    from src.config.settings import settings
    provider = TracerProvider()
    processor = BatchSpanProcessor(
        OTLPSpanExporter(endpoint=settings.otel_exporter_endpoint)
    )
    provider.add_span_processor(processor)
    trace.set_tracer_provider(provider)
    FastAPIInstrumentor.instrument_app(app)


# LLM 调用 Tracer（用于 Provider 内记录 LLM 调用详情）
tracer = trace.get_tracer(__name__)


def record_llm_span(
    provider_name: str,
    model: str,
    input_tokens: int,
    output_tokens: int,
):
    """
    记录 LLM 调用的 span 属性。

    参数：
    - provider_name: 如 "volcengine" / "aliyun"
    - model: 模型名，如 "doubao-seed-2-1-pro"
    - input_tokens: 输入 token 数
    - output_tokens: 输出 token 数
    """
    with tracer.start_as_current_span("llm.call") as span:
        span.set_attribute("gen_ai.system", provider_name)
        span.set_attribute("gen_ai.request.model", model)
        span.set_attribute("gen_ai.usage.input_tokens", input_tokens)
        span.set_attribute("gen_ai.usage.output_tokens", output_tokens)