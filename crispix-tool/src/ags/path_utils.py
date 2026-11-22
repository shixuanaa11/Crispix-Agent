"""工作区相对路径规范化，拒绝路径穿越。"""

from __future__ import annotations

ABSOLUTE_PREFIXES = (
    "/home/user/workspace/",
    "/mnt/workspace/",
    "/mnt/cos/",
    "/workspace/",
)


def normalize_relative_path(raw_path: str) -> str:
    if not raw_path or not raw_path.strip():
        raise ValueError("文件路径不能为空")

    path = raw_path.strip().replace("\\", "/")
    while path.startswith("/"):
        path = path[1:]

    for prefix in ABSOLUTE_PREFIXES:
        normalized_prefix = prefix.lstrip("/")
        if path.startswith(normalized_prefix):
            path = path[len(normalized_prefix) :]
            break

    if ".." in path.split("/"):
        raise ValueError(f"不允许使用 .. 路径穿越: {raw_path}")

    return path


def sanitize_workspace_id(workspace_id: str) -> str:
    """将 workspaceId 转为安全的路径段（禁止 .. 与 /）。"""
    if not workspace_id or not str(workspace_id).strip():
        raise ValueError("workspaceId 不能为空")
    wid = str(workspace_id).strip().replace("\\", "/").strip("/")
    if not wid or ".." in wid.split("/"):
        raise ValueError(f"非法 workspaceId: {workspace_id}")
    return wid.replace("/", "_")


def resolve_workspace_path(
    mount_path: str, relative_path: str, workspace_id: str | None = None
) -> str:
    rel = normalize_relative_path(relative_path)
    base = mount_path.rstrip("/")
    if workspace_id:
        return f"{base}/{sanitize_workspace_id(workspace_id)}/{rel}"
    return f"{base}/{rel}"
