"""
workspaceId → 腾讯云 AGS 沙箱实例管理。

参考：https://cloud.tencent.com/document/product/1814/123816
"""

from __future__ import annotations

import base64
import json
import os
import threading
import time
from typing import Any

import structlog
from e2b.sandbox.filesystem.filesystem import FileType

from src.ags.path_utils import normalize_relative_path, resolve_workspace_path
from src.config.settings import settings

logger = structlog.get_logger(__name__)

_sandbox_cache: dict[str, Any] = {}
_last_activity: dict[str, float] = {}
_workspace_locks: dict[str, threading.Lock] = {}
_cache_lock = threading.Lock()

SKIP_NAMES = {".git", "node_modules", "__pycache__", ".venv"}


def _entry_is_dir(entry: Any) -> bool:
    if hasattr(entry, "is_dir"):
        return bool(entry.is_dir)
    entry_type = getattr(entry, "type", None)
    return entry_type == FileType.DIR or entry_type == "dir"


def apply_e2b_env() -> None:
    if settings.e2b_api_key:
        os.environ["E2B_API_KEY"] = settings.e2b_api_key
    if settings.e2b_domain:
        os.environ["E2B_DOMAIN"] = settings.e2b_domain


def _workspace_lock(workspace_id: str) -> threading.Lock:
    with _cache_lock:
        lock = _workspace_locks.get(workspace_id)
        if lock is None:
            lock = threading.Lock()
            _workspace_locks[workspace_id] = lock
        return lock


def _build_mounts(_workspace_id: str) -> list[dict[str, Any]]:
    """挂载 Tool 级 COS；会话隔离改由路径前缀 /mnt/cos/{workspaceId}/ 实现。

    注：AGS 当前对 x-mounts.subPath 挂载不稳定，subPath 会导致 /mnt/cos 不可访问。
    """
    return [
        {
            "name": settings.ags_cos_mount_name,
            "mountPath": settings.ags_workspace_mount_path,
            "readOnly": False,
        }
    ]


def _workspace_root(workspace_id: str) -> str:
    from src.ags.path_utils import sanitize_workspace_id

    return f"{settings.ags_workspace_mount_path.rstrip('/')}/{sanitize_workspace_id(workspace_id)}"


def _get_sandbox_class():
    apply_e2b_env()
    from e2b_code_interpreter import Sandbox

    return Sandbox


def get_or_create_sandbox(workspace_id: str) -> Any:
    if not workspace_id or not str(workspace_id).strip():
        raise ValueError("workspaceId 不能为空")

    workspace_id = str(workspace_id).strip()
    _cleanup_expired()

    with _cache_lock:
        sandbox = _sandbox_cache.get(workspace_id)
        if sandbox is not None:
            try:
                sandbox.set_timeout(settings.ags_sandbox_timeout)
                _last_activity[workspace_id] = time.time()
                return sandbox
            except Exception:
                logger.warning("ags.sandbox.dead", workspace_id=workspace_id)
                _sandbox_cache.pop(workspace_id, None)
                _last_activity.pop(workspace_id, None)

    mounts = _build_mounts(workspace_id)
    logger.info(
        "ags.sandbox.creating",
        workspace_id=workspace_id,
        template=settings.ags_template,
    )
    sandbox = _get_sandbox_class().create(
        template=settings.ags_template,
        timeout=settings.ags_sandbox_timeout,
        metadata={"x-mounts": json.dumps(mounts)},
    )
    with _cache_lock:
        _sandbox_cache[workspace_id] = sandbox
        _last_activity[workspace_id] = time.time()
    logger.info(
        "ags.sandbox.created",
        workspace_id=workspace_id,
        sandbox_id=sandbox.sandbox_id,
    )
    return sandbox


def release_sandbox(workspace_id: str) -> bool:
    workspace_id = str(workspace_id).strip()
    with _cache_lock:
        sandbox = _sandbox_cache.pop(workspace_id, None)
        _last_activity.pop(workspace_id, None)
        _workspace_locks.pop(workspace_id, None)
    if sandbox is None:
        return False
    try:
        sandbox.kill()
        logger.info("ags.sandbox.released", workspace_id=workspace_id)
        return True
    except Exception as exc:
        logger.warning("ags.sandbox.release_failed", workspace_id=workspace_id, error=str(exc))
        return False


def cached_session_count() -> int:
    return len(_sandbox_cache)


def health_check() -> bool:
    return bool(settings.e2b_api_key and settings.ags_template)


def _cleanup_expired() -> None:
    now = time.time()
    expired = [
        wid
        for wid, last in list(_last_activity.items())
        if now - last > settings.ags_cleanup_after
    ]
    for wid in expired:
        release_sandbox(wid)


def _read_unlocked(sandbox: Any, absolute: str) -> str | None:
    if not sandbox.files.exists(absolute):
        return None
    return sandbox.files.read(absolute)


def read_file(workspace_id: str, relative_file_path: str) -> str | None:
    relative = normalize_relative_path(relative_file_path)
    absolute = resolve_workspace_path(
        settings.ags_workspace_mount_path, relative, workspace_id=workspace_id
    )
    with _workspace_lock(workspace_id):
        sandbox = get_or_create_sandbox(workspace_id)
        return _read_unlocked(sandbox, absolute)


def write_file(workspace_id: str, relative_file_path: str, content: str) -> str:
    relative = normalize_relative_path(relative_file_path)
    absolute = resolve_workspace_path(
        settings.ags_workspace_mount_path, relative, workspace_id=workspace_id
    )
    with _workspace_lock(workspace_id):
        sandbox = get_or_create_sandbox(workspace_id)
        sandbox.files.write(absolute, content if content is not None else "")
    return f"文件写入成功: {relative}"


def modify_file(
    workspace_id: str,
    relative_file_path: str,
    old_content: str,
    new_content: str,
) -> str:
    relative = normalize_relative_path(relative_file_path)
    absolute = resolve_workspace_path(
        settings.ags_workspace_mount_path, relative, workspace_id=workspace_id
    )
    with _workspace_lock(workspace_id):
        sandbox = get_or_create_sandbox(workspace_id)
        existing = _read_unlocked(sandbox, absolute)
        if existing is None:
            return f"文件不存在: {relative}"
        if old_content not in existing:
            return f"未找到匹配的 oldContent，编辑失败: {relative}"
        count = existing.count(old_content)
        if count > 1:
            return f"oldContent 在文件中出现 {count} 次，请提供更精确的上下文"
        sandbox.files.write(absolute, existing.replace(old_content, new_content, 1))
    return f"文件编辑成功: {relative}"


def delete_file(workspace_id: str, relative_file_path: str) -> str:
    relative = normalize_relative_path(relative_file_path)
    absolute = resolve_workspace_path(
        settings.ags_workspace_mount_path, relative, workspace_id=workspace_id
    )
    with _workspace_lock(workspace_id):
        sandbox = get_or_create_sandbox(workspace_id)
        if sandbox.files.exists(absolute):
            sandbox.files.remove(absolute)
    return f"文件删除成功: {relative}"


def exec_command(workspace_id: str, command: str) -> dict[str, Any]:
    if not command or not command.strip():
        raise ValueError("command 不能为空")
    with _workspace_lock(workspace_id):
        sandbox = get_or_create_sandbox(workspace_id)
        result = sandbox.commands.run(
            command,
            cwd=_workspace_root(workspace_id),
            timeout=600,
        )
    return {
        "exit_code": result.exit_code,
        "stdout": result.stdout or "",
        "stderr": result.stderr or "",
    }


def list_dir(workspace_id: str, relative_dir_path: str = "") -> str:
    rel = normalize_relative_path(relative_dir_path) if relative_dir_path else ""
    ws_root = _workspace_root(workspace_id)
    base = resolve_workspace_path(ws_root, rel) if rel else ws_root

    with _workspace_lock(workspace_id):
        sandbox = get_or_create_sandbox(workspace_id)
        entries = sandbox.files.list(base)

    lines: list[str] = []
    for entry in sorted(entries, key=lambda e: (not _entry_is_dir(e), e.name)):
        if entry.name in SKIP_NAMES:
            continue
        prefix = "[DIR] " if _entry_is_dir(entry) else "[FILE]"
        display = f"{rel}/{entry.name}" if rel else entry.name
        lines.append(f"{prefix}{display}")
    return "\n".join(lines) if lines else "(empty)"


def build_project(workspace_id: str) -> str:
    with _workspace_lock(workspace_id):
        sandbox = get_or_create_sandbox(workspace_id)
        ws_root = _workspace_root(workspace_id)
        install = sandbox.commands.run(
            "npm install",
            cwd=ws_root,
            timeout=600,
        )
        if install.exit_code != 0:
            return f"npm install 失败: {install.stderr or install.stdout}"
        build = sandbox.commands.run(
            "npm run build",
            cwd=ws_root,
            timeout=600,
        )
        if build.exit_code != 0:
            return f"npm run build 失败: {build.stderr or build.stdout}"
    return "构建成功"


def _walk_files(sandbox: Any, dir_path: str, rel_prefix: str, out: list[dict[str, str]]) -> None:
    for entry in sandbox.files.list(dir_path):
        name = entry.name
        if name in SKIP_NAMES:
            continue
        abs_path = f"{dir_path.rstrip('/')}/{name}"
        rel_path = f"{rel_prefix}/{name}" if rel_prefix else name
        if _entry_is_dir(entry):
            _walk_files(sandbox, abs_path, rel_path, out)
        else:
            raw = sandbox.files.read(abs_path)
            if isinstance(raw, bytes):
                out.append(
                    {
                        "relativePath": rel_path,
                        "encoding": "base64",
                        "content": base64.b64encode(raw).decode("ascii"),
                    }
                )
            else:
                out.append(
                    {
                        "relativePath": rel_path,
                        "encoding": "utf-8",
                        "content": raw,
                    }
                )


def materialize(workspace_id: str, sub_path: str = "") -> list[dict[str, str]]:
    rel_root = normalize_relative_path(sub_path) if sub_path else ""
    ws_root = _workspace_root(workspace_id)
    root = resolve_workspace_path(ws_root, rel_root) if rel_root else ws_root
    files_out: list[dict[str, str]] = []
    with _workspace_lock(workspace_id):
        sandbox = get_or_create_sandbox(workspace_id)
        _walk_files(sandbox, root, rel_root, files_out)
    return files_out
