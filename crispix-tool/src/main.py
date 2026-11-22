"""
crispix-tool FastAPI 入口。

职责：
- 创建 FastAPI app 实例
- 注册中间件链（RequestID → Exception → Timeout → CORS）
- 注册路由（search / health / sandbox）
- 初始化可观测性（structlog / Prometheus / OpenTelemetry）

中间件执行顺序（add_middleware 是栈式，先注册的后执行）：
  请求进入 → RequestIDMiddleware → ExceptionMiddleware → TimeoutMiddleware → CORS → AccessLog → 路由处理
"""

from contextlib import asynccontextmanager
from fastapi import FastAPI
from fastapi.middleware.cors import CORSMiddleware
import structlog
from src.config.observability import setup_logging, setup_metrics, setup_tracing
from src.config.settings import settings
from src.middleware import (
    RequestIDMiddleware,
    ExceptionMiddleware,
    TimeoutMiddleware,
    AccessLogMiddleware,
)
from src.routes import search, health, sandbox, workspace

logger = structlog.get_logger(__name__)


@asynccontextmanager
async def lifespan(app: FastAPI):
    """应用生命周期：启动时初始化 structlog，关闭时无需额外清理"""
    setup_logging()
    from src.ags.sandbox_manager import apply_e2b_env

    apply_e2b_env()
    logger.info(
        "app.startup",
        version="0.1.0",
        sandbox_configured=bool(settings.e2b_api_key),
        sandbox_template=settings.sandbox_template,
        sandbox_timeout=settings.sandbox_timeout,
        ags_template=settings.ags_template,
        ags_mount_path=settings.ags_workspace_mount_path,
    )
    yield
    logger.info("app.shutdown")


# ---------------------------------------------------------------------------
# FastAPI app 实例
# ---------------------------------------------------------------------------
app = FastAPI(
    title="crispix-tool",
    version="0.1.0",
    description="多 Provider 聚合代理服务——搜索、抓取、AGS 工作区文件与命令",
    lifespan=lifespan,
)

# ---------------------------------------------------------------------------
# 中间件注册（栈式顺序：add_middleware 先注册的后执行）
# 实际执行顺序：RequestID → Exception → Timeout → CORS → AccessLog → 路由
# ---------------------------------------------------------------------------
# 1. RequestIDMiddleware —— 最外层，为每个请求注入 request_id
app.add_middleware(RequestIDMiddleware)

# 2. ExceptionMiddleware —— 兜底所有未捕获异常，返回统一 500
app.add_middleware(ExceptionMiddleware)

# 3. TimeoutMiddleware —— 请求级硬超时 150s，超时返回 504
#    图片搜索含模型推理 + 网络搜索，实测约 54s，留足裕量
app.add_middleware(TimeoutMiddleware, timeout=150.0)

# 4. CORS —— 最内层，仅开发环境启用（生产应在网关层处理）
app.add_middleware(
    CORSMiddleware,
    allow_origins=["*"],
    allow_credentials=True,
    allow_methods=["*"],
    allow_headers=["*"],
)

# 5. AccessLogMiddleware —— 记录每个请求的访问日志
app.add_middleware(AccessLogMiddleware)

# ---------------------------------------------------------------------------
# 可观测性初始化
# ---------------------------------------------------------------------------
setup_metrics(app)   # Prometheus 指标采集 + /metrics 端点
setup_tracing(app)   # OpenTelemetry 链路追踪

# ---------------------------------------------------------------------------
# 路由注册
# ---------------------------------------------------------------------------
app.include_router(health.router)     # GET /health, GET /ready
app.include_router(search.router)     # POST /api/v1/search/web|image|text-to-image|fetch
app.include_router(sandbox.router)    # GET /v1/sandbox/health, POST /v1/sandbox/bash|file/*（旧 Gateway）
app.include_router(workspace.router)  # POST /read|write|modify|exec … AGS 工作区（Java AgsSidecarClient）