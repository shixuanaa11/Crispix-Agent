"""
健康检查路由 —— 提供 K8s 探针和 Provider 可用性检查。

端点：
- GET /health: K8s liveness probe，只要进程存活就返回 ok
- GET /ready:  K8s readiness probe，检查所有 Provider 是否可用
- GET /metrics: Prometheus 指标（由 observability.py 注册）
"""

import structlog
from fastapi import APIRouter
from src.dependencies import get_all_providers
from src.providers.sandbox import health_check as sandbox_health_check
from src.ags.sandbox_manager import health_check as ags_workspace_health_check

logger = structlog.get_logger(__name__)

router = APIRouter(tags=["health"])


@router.get("/health")
async def health():
    """
    K8s Liveness Probe。

    只要进程存活就返回 ok，不做任何外部依赖检查。
    如果这个端点挂了，K8s 会重启 Pod。
    """
    return {"status": "ok"}


@router.get("/ready")
async def ready():
    """
    K8s Readiness Probe。

    检查所有 Provider 的可用性：
    - ok:      API Key 已配置，Provider 可用
    - degraded: API Key 已配置但健康检查失败（如网络不通）
    - down:    健康检查抛出异常

    整体状态：
    - ok:      所有 Provider 都在 ok 状态
    - degraded: 至少一个 Provider 在 degraded 或 down 状态

    如果这个端点返回非 ok，K8s 会将 Pod 从 Service 中移除。
    """
    providers = get_all_providers()
    status = {}

    for name, provider in providers.items():
        try:
            ok = await provider.health_check()
            status[name] = "ok" if ok else "degraded"
            logger.debug(
                "health.provider_check",
                provider=name,
                status=status[name],
            )
        except Exception:
            status[name] = "down"
            logger.warning(
                "health.provider_check_failed",
                provider=name,
            )

    overall = "ok" if all(v == "ok" for v in status.values()) else "degraded"

    # 检查沙箱可用性
    try:
        sandbox_ok = await sandbox_health_check()
        status["sandbox"] = "ok" if sandbox_ok else "degraded"
        if not sandbox_ok:
            overall = "degraded"
    except Exception:
        status["sandbox"] = "down"
        overall = "degraded"

    try:
        ags_ok = ags_workspace_health_check()
        status["ags_workspace"] = "ok" if ags_ok else "degraded"
        if not ags_ok:
            overall = "degraded"
    except Exception:
        status["ags_workspace"] = "down"
        overall = "degraded"

    if overall != "ok":
        degraded_providers = [k for k, v in status.items() if v != "ok"]
        logger.warning(
            "health.ready.degraded",
            overall=overall,
            degraded_providers=degraded_providers,
            providers=status,
        )
    else:
        logger.info("health.ready", overall=overall, providers=status)

    return {"status": overall, "providers": status}