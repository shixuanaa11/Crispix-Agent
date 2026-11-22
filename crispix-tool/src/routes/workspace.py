"""
AGS 工作区路由 —— 与 Java AgsSidecarClient 契约一致（/read、/write、/exec 等）。

与搜索路由同属 crispix-tool 单进程，统一端口（默认 8000）。
"""

import structlog
from fastapi import APIRouter, HTTPException

from src.ags import sandbox_manager as sm
from src.models.workspace import (
    BuildRequest,
    DeleteRequest,
    ExecRequest,
    ListRequest,
    MaterializeRequest,
    MaterializeResponse,
    ModifyRequest,
    ReadRequest,
    WorkspaceApiResponse,
    WriteRequest,
)

logger = structlog.get_logger(__name__)

router = APIRouter(tags=["workspace"])


@router.post("/read", response_model=WorkspaceApiResponse)
def read_file(req: ReadRequest) -> WorkspaceApiResponse:
    try:
        content = sm.read_file(req.workspace_id, req.relative_file_path)
        if content is None:
            return WorkspaceApiResponse(
                success=False, error=f"文件不存在: {req.relative_file_path}"
            )
        return WorkspaceApiResponse(success=True, result=content)
    except ValueError as exc:
        return WorkspaceApiResponse(success=False, error=str(exc))
    except Exception as exc:
        logger.exception("workspace.read.failed", workspace_id=req.workspace_id)
        return WorkspaceApiResponse(success=False, error=str(exc))


@router.post("/write", response_model=WorkspaceApiResponse)
def write_file(req: WriteRequest) -> WorkspaceApiResponse:
    try:
        msg = sm.write_file(
            req.workspace_id, req.relative_file_path, req.content
        )
        return WorkspaceApiResponse(success=True, result=msg)
    except ValueError as exc:
        return WorkspaceApiResponse(success=False, error=str(exc))
    except Exception as exc:
        logger.exception("workspace.write.failed", workspace_id=req.workspace_id)
        return WorkspaceApiResponse(success=False, error=str(exc))


@router.post("/modify", response_model=WorkspaceApiResponse)
def modify_file(req: ModifyRequest) -> WorkspaceApiResponse:
    try:
        msg = sm.modify_file(
            req.workspace_id,
            req.relative_file_path,
            req.old_content,
            req.new_content,
        )
        success = msg.startswith("文件编辑成功")
        return WorkspaceApiResponse(
            success=success,
            result=msg if success else None,
            error=None if success else msg,
        )
    except ValueError as exc:
        return WorkspaceApiResponse(success=False, error=str(exc))
    except Exception as exc:
        logger.exception("workspace.modify.failed", workspace_id=req.workspace_id)
        return WorkspaceApiResponse(success=False, error=str(exc))


@router.post("/delete", response_model=WorkspaceApiResponse)
def delete_file(req: DeleteRequest) -> WorkspaceApiResponse:
    try:
        msg = sm.delete_file(req.workspace_id, req.relative_file_path)
        return WorkspaceApiResponse(success=True, result=msg)
    except ValueError as exc:
        return WorkspaceApiResponse(success=False, error=str(exc))
    except Exception as exc:
        logger.exception("workspace.delete.failed", workspace_id=req.workspace_id)
        return WorkspaceApiResponse(success=False, error=str(exc))


@router.post("/list", response_model=WorkspaceApiResponse)
def list_dir(req: ListRequest) -> WorkspaceApiResponse:
    try:
        tree = sm.list_dir(req.workspace_id, req.relative_dir_path)
        return WorkspaceApiResponse(success=True, result=tree)
    except ValueError as exc:
        return WorkspaceApiResponse(success=False, error=str(exc))
    except Exception as exc:
        logger.exception("workspace.list.failed", workspace_id=req.workspace_id)
        return WorkspaceApiResponse(success=False, error=str(exc))


@router.post("/exec", response_model=WorkspaceApiResponse)
def exec_command(req: ExecRequest) -> WorkspaceApiResponse:
    try:
        result = sm.exec_command(req.workspace_id, req.command)
        return WorkspaceApiResponse(success=True, result=result)
    except ValueError as exc:
        return WorkspaceApiResponse(success=False, error=str(exc))
    except Exception as exc:
        logger.exception("workspace.exec.failed", workspace_id=req.workspace_id)
        return WorkspaceApiResponse(success=False, error=str(exc))


@router.post("/build", response_model=WorkspaceApiResponse)
def build_project(req: BuildRequest) -> WorkspaceApiResponse:
    try:
        msg = sm.build_project(req.workspace_id)
        success = msg == "构建成功"
        return WorkspaceApiResponse(
            success=success,
            result=msg if success else None,
            error=None if success else msg,
        )
    except Exception as exc:
        logger.exception("workspace.build.failed", workspace_id=req.workspace_id)
        return WorkspaceApiResponse(success=False, error=str(exc))


@router.post("/materialize", response_model=MaterializeResponse)
def materialize(req: MaterializeRequest) -> MaterializeResponse:
    try:
        files = sm.materialize(req.workspace_id, req.sub_path)
        return MaterializeResponse(success=True, files=files)
    except ValueError as exc:
        return MaterializeResponse(success=False, error=str(exc))
    except Exception as exc:
        logger.exception("workspace.materialize.failed", workspace_id=req.workspace_id)
        return MaterializeResponse(success=False, error=str(exc))


@router.delete("/sandbox/{workspace_id}")
def release_sandbox(workspace_id: str) -> dict:
    released = sm.release_sandbox(workspace_id)
    if not released:
        raise HTTPException(status_code=404, detail="sandbox not found")
    return {"success": True, "result": f"沙箱已释放: {workspace_id}"}


@router.get("/workspace/health")
def workspace_health() -> dict:
    """AGS 工作区子系统健康检查（区别于进程级 GET /health）。"""
    from src.config.settings import settings

    return {
        "status": "ok" if sm.health_check() else "degraded",
        "e2b_configured": bool(settings.e2b_api_key),
        "cached_sessions": sm.cached_session_count(),
        "template": settings.ags_template,
        "mount_path": settings.ags_workspace_mount_path,
    }
