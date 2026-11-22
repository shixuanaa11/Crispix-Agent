"""
E2B 沙箱 Provider —— 代码执行和文件系统操作。

基于 E2B SDK 管理云端隔离 Linux 沙箱实例，为 Java Agent 后端提供：
- Bash 命令执行
- 文件读写 / 编辑 / 列表 / 删除 / 下载链接

核心设计原则：
- 每个 session_id 对应一个沙箱实例，session 级别复用
- 沙箱超时后自动暂停（pause）而非销毁（kill），保留文件系统状态
- 有新的请求时自动恢复（auto_resume）沙箱
- 超过清理时间无活动后自动清理沙箱

沙箱生命周期：
  创建(create) → 运行(running) ──超时──→ 暂停(paused)
       ↑                      │                  │
       │                      │ kill()    auto_resume │ (收到请求)
       │                      v                  v
       └── 重新创建 ──── 已销毁(destroyed) ←── 恢复(running)

关键配置：
- SANDBOX_TIMEOUT: 沙箱存活时间，默认 600s
- SANDBOX_CLEANUP_AFTER: 无活动后清理时间，默认 7200s
- SANDBOX_TEMPLATE: 沙箱模板，默认 base（含 Python3、Node.js 等）
"""

import asyncio
import time
import structlog
from e2b import Sandbox
from src.config.settings import settings
from src.config.observability import sandbox_active_sessions, sandbox_cleanup_total

logger = structlog.get_logger(__name__)

# E2B 沙箱默认工作目录；Java 记忆层使用相对路径（如 _workspace/events.jsonl）
SANDBOX_HOME = "/home/user"

# per-session 写入锁：Plan-Solve 多线程并发 append/overwrite 时串行化
_session_locks: dict[str, asyncio.Lock] = {}

# 模块加载时记录配置状态
logger.info(
    "sandbox.provider.initialized",
    api_key_configured=bool(settings.e2b_api_key),
    template=settings.sandbox_template,
    timeout=settings.sandbox_timeout,
    cleanup_after=settings.sandbox_cleanup_after,
)

# 全局沙箱缓存：session_id → Sandbox 实例
_sandbox_cache: dict[str, Sandbox] = {}

# 每个 session 的最后活动时间戳
_last_activity: dict[str, float] = {}


def normalize_sandbox_path(file_path: str) -> str:
    """
    将 Java 记忆层相对路径转为沙箱绝对路径。

    例：_workspace/events.jsonl → /home/user/_workspace/events.jsonl
    已是绝对路径则原样返回。
    """
    path = file_path.strip()
    if not path:
        return path
    if path.startswith("/"):
        return path
    return f"{SANDBOX_HOME}/{path.lstrip('/')}"


def get_session_lock(session_id: str) -> asyncio.Lock:
    """获取 session 级 asyncio 锁（append / read-tail / overwrite 串行化）。"""
    lock = _session_locks.get(session_id)
    if lock is None:
        lock = asyncio.Lock()
        _session_locks[session_id] = lock
    return lock


def append_to_file(session_id: str, file_path: str, content: str) -> None:
    """
    向沙箱文件末尾追加内容（不存在则创建）。

    在 per-session 锁内调用；E2B SDK 无原生 append，采用读-改-写。
    """
    sandbox = get_or_create_sandbox(session_id)
    normalized = normalize_sandbox_path(file_path)
    if sandbox.files.exists(normalized):
        existing = sandbox.files.read(normalized)
        new_content = existing + content
    else:
        new_content = content
    sandbox.files.write(normalized, new_content)


def read_file_tail(session_id: str, file_path: str, lines: int) -> tuple[str, int]:
    """
    读取文件末尾 N 行。

    返回 (content, 实际行数)；文件不存在时返回 ("", 0)。
    """
    sandbox = get_or_create_sandbox(session_id)
    normalized = normalize_sandbox_path(file_path)
    if not sandbox.files.exists(normalized):
        return "", 0

    raw = sandbox.files.read(normalized)
    if not raw:
        return "", 0

    all_lines = raw.splitlines()
    if lines <= 0:
        tail_lines = all_lines
    else:
        tail_lines = all_lines[-lines:]

    if not tail_lines:
        return "", 0

    return "\n".join(tail_lines) + "\n", len(tail_lines)


def get_or_create_sandbox(session_id: str) -> Sandbox:
    """
    获取或创建沙箱实例。

    策略：
    1. 先清理过期沙箱
    2. 如果缓存中存在，尝试续期（set_timeout）并返回
    3. 如果续期失败（沙箱已暂停/销毁），从缓存移除并重新创建
    4. 如果缓存中不存在，创建新沙箱

    参数：
    - session_id: 会话 ID，用于关联沙箱实例

    返回：
    - Sandbox: E2B 沙箱实例

    异常：
    - 创建失败时抛出 E2B 异常，由上层路由处理
    """
    _cleanup_expired()

    if session_id in _sandbox_cache:
        sandbox = _sandbox_cache[session_id]
        try:
            # 每次活动续期，防止沙箱超时暂停
            sandbox.set_timeout(settings.sandbox_timeout)
            _last_activity[session_id] = time.time()
            logger.debug(
                "sandbox.session_reused",
                session_id=session_id,
                sandbox_id=sandbox.sandbox_id,
            )
            return sandbox
        except Exception:
            logger.warning(
                "sandbox.session_dead_recreating",
                session_id=session_id,
            )
            _sandbox_cache.pop(session_id, None)
            _last_activity.pop(session_id, None)

    logger.info(
        "sandbox.creating",
        session_id=session_id,
        template=settings.sandbox_template,
    )
    sandbox = Sandbox.create(
        template=settings.sandbox_template,
        timeout=settings.sandbox_timeout,
        api_key=settings.e2b_api_key,
        lifecycle={
            "on_timeout": "pause",   # 超时暂停而非销毁，保留文件系统
            "auto_resume": True,     # 有请求时自动恢复暂停的沙箱
        },
    )
    _sandbox_cache[session_id] = sandbox
    _last_activity[session_id] = time.time()
    sandbox_active_sessions.inc()
    logger.info(
        "sandbox.created",
        session_id=session_id,
        sandbox_id=sandbox.sandbox_id,
    )
    return sandbox


def get_cached_session_count() -> int:
    """获取当前缓存的沙箱会话数量（供健康检查使用）。"""
    return len(_sandbox_cache)


def _cleanup_expired() -> None:
    """
    清理超过 CLEANUP_AFTER 秒无活动的沙箱。

    清理策略：
    - 遍历 _last_activity，找到超时的 session
    - 调用 sandbox.kill() 销毁沙箱
    - 从缓存和活动记录中移除
    """
    now = time.time()
    expired = [
        sid for sid, last in _last_activity.items()
        if now - last > settings.sandbox_cleanup_after
    ]
    for sid in expired:
        logger.info("sandbox.cleaning_up", session_id=sid)
        try:
            sandbox = _sandbox_cache.pop(sid, None)
            if sandbox:
                sandbox.kill()
                sandbox_cleanup_total.labels(status="success").inc()
        except Exception as e:
            sandbox_cleanup_total.labels(status="error").inc()
            logger.warning(
                "sandbox.cleanup_error",
                session_id=sid,
                error=str(e)[:200],
            )
        _last_activity.pop(sid, None)
        _session_locks.pop(sid, None)
    if expired:
        logger.info(
            "sandbox.cleanup_done",
            cleaned_count=len(expired),
            remaining_count=len(_sandbox_cache),
        )


async def health_check() -> bool:
    """检查 E2B API Key 是否已配置。"""
    return bool(settings.e2b_api_key)