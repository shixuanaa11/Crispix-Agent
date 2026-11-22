"""
沙箱路由 —— 对外暴露 E2B Sandbox REST API 端点。

端点：
- GET  /health                         → 沙箱健康检查（含缓存会话数）
- POST /v1/sandbox/bash/exec           → 执行 Bash 命令
- POST /v1/sandbox/file/read           → 读取文件
- POST /v1/sandbox/file/write          → 写入文件
- POST /v1/sandbox/file/edit           → 编辑文件（字符串替换）
- POST /v1/sandbox/file/list           → 列出目录文件
- POST /v1/sandbox/file/remove         → 删除文件
- POST /v1/sandbox/file/download-url   → 生成下载链接
- POST /v1/sandbox/file/append         → 追加写入（JSONL 记忆热层）
- POST /v1/sandbox/file/read-tail      → 读取文件末尾 N 行

每个 session_id 对应一个沙箱实例，session 级别复用。
"""

import structlog
from fastapi import APIRouter, HTTPException
from src.models.requests import (
    BashExecRequest,
    FileReadRequest,
    FileWriteRequest,
    FileEditRequest,
    FileListRequest,
    FileRemoveRequest,
    FileDownloadUrlRequest,
    FileAppendRequest,
    FileReadTailRequest,
)
from src.models.responses import (
    SandboxHealthResponse,
    BashExecResponse,
    FileReadResponse,
    FileWriteResponse,
    FileEditResponse,
    FileListResponse,
    FileEntryItem,
    FileRemoveResponse,
    FileDownloadUrlResponse,
    FileAppendResponse,
    FileReadTailResponse,
)
from src.providers.sandbox import (
    append_to_file,
    get_cached_session_count,
    get_or_create_sandbox,
    get_session_lock,
    normalize_sandbox_path,
    read_file_tail,
)

logger = structlog.get_logger(__name__)

router = APIRouter(prefix="/v1/sandbox", tags=["sandbox"])


# ---------------------------------------------------------------------------
# GET /health
# ---------------------------------------------------------------------------

@router.get("/health", response_model=SandboxHealthResponse)
async def sandbox_health():
    """
    沙箱健康检查。

    返回服务状态和当前缓存的沙箱会话数。
    供 Java Agent 在启动时验证 Gateway 连通性。
    """
    return SandboxHealthResponse(
        status="ok",
        cached_sessions=get_cached_session_count(),
    )


# ---------------------------------------------------------------------------
# POST /v1/sandbox/bash/exec
# ---------------------------------------------------------------------------

@router.post("/bash/exec", response_model=BashExecResponse)
async def bash_exec(req: BashExecRequest):
    """
    在沙箱中执行 Bash 命令。

    请求示例：
    {"session_id": "req-abc-123", "command": "python3 -c \\"print('hello')\\""}

    返回命令的退出码、标准输出和标准错误输出。
    """
    logger.info(
        "sandbox.bash_exec.request",
        session_id=req.session_id,
        command=req.command[:200],
    )

    try:
        sandbox = get_or_create_sandbox(req.session_id)
        result = sandbox.commands.run(req.command)
        logger.info(
            "sandbox.bash_exec.done",
            session_id=req.session_id,
            exit_code=result.exit_code,
        )
        return BashExecResponse(
            exit_code=result.exit_code,
            stdout=result.stdout,
            stderr=result.stderr,
        )
    except Exception as e:
        logger.error(
            "sandbox.bash_exec.failed",
            session_id=req.session_id,
            error=str(e)[:200],
        )
        raise HTTPException(status_code=500, detail=str(e))


# ---------------------------------------------------------------------------
# POST /v1/sandbox/file/read
# ---------------------------------------------------------------------------

@router.post("/file/read", response_model=FileReadResponse)
async def file_read(req: FileReadRequest):
    """
    读取沙箱中的文件内容。

    请求示例：
    {"session_id": "req-abc-123", "file_path": "/home/user/workspace/script.py"}

    成功返回文件内容，文件不存在时返回 success=false + 错误信息。
    """
    logger.info(
        "sandbox.file_read.request",
        session_id=req.session_id,
        file_path=req.file_path,
    )

    try:
        sandbox = get_or_create_sandbox(req.session_id)
        if not sandbox.files.exists(req.file_path):
            logger.info(
                "sandbox.file_read.not_found",
                session_id=req.session_id,
                file_path=req.file_path,
            )
            return FileReadResponse(
                success=False,
                error=f"文件不存在: {req.file_path}",
            )

        content = sandbox.files.read(req.file_path)
        logger.info(
            "sandbox.file_read.done",
            session_id=req.session_id,
            file_path=req.file_path,
            content_length=len(content),
        )
        return FileReadResponse(
            success=True,
            content=content,
            file_path=req.file_path,
        )
    except Exception as e:
        logger.error(
            "sandbox.file_read.failed",
            session_id=req.session_id,
            error=str(e)[:200],
        )
        return FileReadResponse(
            success=False,
            error=f"文件不存在: {req.file_path}",
        )


# ---------------------------------------------------------------------------
# POST /v1/sandbox/file/write
# ---------------------------------------------------------------------------

@router.post("/file/write", response_model=FileWriteResponse)
async def file_write(req: FileWriteRequest):
    """
    在沙箱中写入文件。

    E2B SDK 的 files.write() 自动创建父目录，无需手动 mkdir -p。

    请求示例：
    {"session_id": "req-abc-123", "file_path": "/home/user/workspace/report.html", "content": "<html>...</html>"}
    """
    logger.info(
        "sandbox.file_write.request",
        session_id=req.session_id,
        file_path=req.file_path,
        content_length=len(req.content),
    )

    try:
        sandbox = get_or_create_sandbox(req.session_id)
        # E2B SDK 的 files.write() 自动创建父目录，无需额外处理
        sandbox.files.write(req.file_path, req.content)
        logger.info(
            "sandbox.file_write.done",
            session_id=req.session_id,
            file_path=req.file_path,
        )
        return FileWriteResponse(
            success=True,
            file_path=req.file_path,
        )
    except Exception as e:
        logger.error(
            "sandbox.file_write.failed",
            session_id=req.session_id,
            error=str(e)[:200],
        )
        return FileWriteResponse(
            success=False,
            error=str(e),
        )


# ---------------------------------------------------------------------------
# POST /v1/sandbox/file/edit
# ---------------------------------------------------------------------------

@router.post("/file/edit", response_model=FileEditResponse)
async def file_edit(req: FileEditRequest):
    """
    编辑沙箱中的文件（字符串替换）。

    读取文件内容，用 new_string 替换 old_string 后写回文件。
    替换规则：
    - old_string 必须与文件内容完全匹配（含空格和缩进）
    - 如果 old_string 唯一匹配，执行替换
    - 如果 old_string 多处匹配，返回错误提示提供更精确的上下文
    - 如果 old_string 没有匹配，返回错误

    请求示例：
    {"session_id": "req-abc-123", "file_path": "/home/user/workspace/script.py",
     "old_string": "print('hello')", "new_string": "print('hello world')"}
    """
    logger.info(
        "sandbox.file_edit.request",
        session_id=req.session_id,
        file_path=req.file_path,
        old_string=req.old_string[:100],
    )

    try:
        sandbox = get_or_create_sandbox(req.session_id)

        # 先读取文件内容
        if not sandbox.files.exists(req.file_path):
            return FileEditResponse(
                success=False,
                error=f"文件不存在: {req.file_path}",
            )

        content = sandbox.files.read(req.file_path)

        # 检查匹配次数
        match_count = content.count(req.old_string)
        if match_count == 0:
            return FileEditResponse(
                success=False,
                error=f"未找到匹配的文本: {req.old_string[:100]}",
            )
        if match_count > 1:
            return FileEditResponse(
                success=False,
                error=f"找到 {match_count} 处匹配，请提供更精确的上下文使匹配唯一",
            )

        # 唯一匹配，执行替换并写回
        new_content = content.replace(req.old_string, req.new_string)
        sandbox.files.write(req.file_path, new_content)
        logger.info(
            "sandbox.file_edit.done",
            session_id=req.session_id,
            file_path=req.file_path,
        )
        return FileEditResponse(
            success=True,
            file_path=req.file_path,
        )
    except Exception as e:
        logger.error(
            "sandbox.file_edit.failed",
            session_id=req.session_id,
            error=str(e)[:200],
        )
        return FileEditResponse(
            success=False,
            error=str(e),
        )


# ---------------------------------------------------------------------------
# POST /v1/sandbox/file/list
# ---------------------------------------------------------------------------

@router.post("/file/list", response_model=FileListResponse)
async def file_list(req: FileListRequest):
    """
    列出沙箱中指定目录的文件和子目录。

    帮助 Agent 了解沙箱文件系统中已有哪些文件，
    避免写入重名文件或读取不存在的文件。

    请求示例：
    {"session_id": "req-abc-123", "dir_path": "/home/user/workspace", "depth": 1}
    """
    logger.info(
        "sandbox.file_list.request",
        session_id=req.session_id,
        dir_path=req.dir_path,
        depth=req.depth,
    )

    try:
        sandbox = get_or_create_sandbox(req.session_id)
        entries = sandbox.files.list(req.dir_path, depth=req.depth)
        files = [
            FileEntryItem(
                name=e.name,
                type=e.type.value if hasattr(e.type, "value") else str(e.type),
                path=e.path,
            )
            for e in entries
        ]
        logger.info(
            "sandbox.file_list.done",
            session_id=req.session_id,
            file_count=len(files),
        )
        return FileListResponse(
            success=True,
            files=files,
        )
    except Exception as e:
        logger.error(
            "sandbox.file_list.failed",
            session_id=req.session_id,
            error=str(e)[:200],
        )
        return FileListResponse(
            success=False,
            error=str(e),
        )


# ---------------------------------------------------------------------------
# POST /v1/sandbox/file/remove
# ---------------------------------------------------------------------------

@router.post("/file/remove", response_model=FileRemoveResponse)
async def file_remove(req: FileRemoveRequest):
    """
    删除沙箱中的文件或目录。

    请求示例：
    {"session_id": "req-abc-123", "file_path": "/home/user/workspace/temp.txt"}
    """
    logger.info(
        "sandbox.file_remove.request",
        session_id=req.session_id,
        file_path=req.file_path,
    )

    try:
        sandbox = get_or_create_sandbox(req.session_id)
        sandbox.files.remove(req.file_path)
        logger.info(
            "sandbox.file_remove.done",
            session_id=req.session_id,
            file_path=req.file_path,
        )
        return FileRemoveResponse(
            success=True,
            file_path=req.file_path,
        )
    except Exception as e:
        logger.error(
            "sandbox.file_remove.failed",
            session_id=req.session_id,
            error=str(e)[:200],
        )
        return FileRemoveResponse(
            success=False,
            error=str(e),
        )


# ---------------------------------------------------------------------------
# POST /v1/sandbox/file/download-url
# ---------------------------------------------------------------------------

@router.post("/file/download-url", response_model=FileDownloadUrlResponse)
async def file_download_url(req: FileDownloadUrlRequest):
    """
    生成沙箱文件的预签名下载链接。

    请求示例：
    {"session_id": "req-abc-123", "file_path": "/home/user/workspace/report.html"}
    """
    logger.info(
        "sandbox.file_download_url.request",
        session_id=req.session_id,
        file_path=req.file_path,
    )

    try:
        sandbox = get_or_create_sandbox(req.session_id)
        url = sandbox.files.download_url(req.file_path)
        logger.info(
            "sandbox.file_download_url.done",
            session_id=req.session_id,
            file_path=req.file_path,
        )
        return FileDownloadUrlResponse(
            success=True,
            url=url,
            file_path=req.file_path,
        )
    except Exception as e:
        logger.error(
            "sandbox.file_download_url.failed",
            session_id=req.session_id,
            error=str(e)[:200],
        )
        return FileDownloadUrlResponse(
            success=False,
            error=str(e),
        )


# ---------------------------------------------------------------------------
# POST /v1/sandbox/file/append
# ---------------------------------------------------------------------------

@router.post("/file/append", response_model=FileAppendResponse)
async def file_append(req: FileAppendRequest):
    """
    追加内容到沙箱文件末尾（不存在则创建）。

    用于记忆热层 JSONL：events.jsonl、offload.jsonl 等 append-only 写入。
    同一 session 的并发 append 由 per-session asyncio.Lock 串行化。

    请求示例：
    {"session_id": "conv-001", "file_path": "_workspace/events.jsonl",
     "content": "{\\"seq\\":1,...}\\n"}
    """
    normalized = normalize_sandbox_path(req.file_path)
    logger.info(
        "sandbox.file_append.request",
        session_id=req.session_id,
        file_path=normalized,
        content_length=len(req.content),
    )

    try:
        async with get_session_lock(req.session_id):
            append_to_file(req.session_id, req.file_path, req.content)
        logger.info(
            "sandbox.file_append.done",
            session_id=req.session_id,
            file_path=normalized,
        )
        return FileAppendResponse(success=True, file_path=normalized)
    except Exception as e:
        logger.error(
            "sandbox.file_append.failed",
            session_id=req.session_id,
            error=str(e)[:200],
        )
        return FileAppendResponse(success=False, error=str(e))


# ---------------------------------------------------------------------------
# POST /v1/sandbox/file/read-tail
# ---------------------------------------------------------------------------

@router.post("/file/read-tail", response_model=FileReadTailResponse)
async def file_read_tail(req: FileReadTailRequest):
    """
    读取沙箱文件末尾 N 行。

    用于 offload 摘要注入：只取最近若干条，避免 read 全文。

    请求示例：
    {"session_id": "conv-001", "file_path": "_workspace/offload/offload.jsonl", "lines": 20}
    """
    normalized = normalize_sandbox_path(req.file_path)
    logger.info(
        "sandbox.file_read_tail.request",
        session_id=req.session_id,
        file_path=normalized,
        lines=req.lines,
    )

    try:
        async with get_session_lock(req.session_id):
            content, line_count = read_file_tail(
                req.session_id, req.file_path, req.lines
            )
        logger.info(
            "sandbox.file_read_tail.done",
            session_id=req.session_id,
            file_path=normalized,
            lines_returned=line_count,
        )
        return FileReadTailResponse(
            success=True,
            content=content,
            lines=line_count,
            file_path=normalized,
        )
    except Exception as e:
        logger.error(
            "sandbox.file_read_tail.failed",
            session_id=req.session_id,
            error=str(e)[:200],
        )
        return FileReadTailResponse(success=False, error=str(e))