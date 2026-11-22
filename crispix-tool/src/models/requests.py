"""
请求模型 —— 定义所有 API 端点的 Pydantic 请求体。

所有模型使用 Pydantic v2 的 Field 进行参数校验：
- min_length / max_length: 字符串长度限制
- ge / le: 数值范围限制
- description: 自动生成 OpenAPI 文档
"""

from pydantic import BaseModel, Field
from typing import Literal


class WebSearchRequest(BaseModel):
    """文本搜索请求"""

    query: str = Field(
        ...,
        min_length=1,
        max_length=500,
        description="搜索关键词，1-500 字符",
    )
    max_results: int = Field(
        default=5,
        ge=1,
        le=10,
        description="返回结果数量，范围 1-10",
    )


class ImageSearchRequest(BaseModel):
    """以图搜图请求"""

    image_url: str = Field(
        ...,
        description="图片公网 URL（需可公网访问）",
    )
    description: str = Field(
        default="",
        max_length=200,
        description="可选，对图片的文字描述（辅助搜索更精准）",
    )


class FetchRequest(BaseModel):
    """网页抓取请求"""

    url: str = Field(
        ...,
        description="目标网页 URL",
    )
    mode: Literal["markdown", "branding", "brief"] = Field(
        default="markdown",
        description="抓取模式：markdown=正文, branding=品牌参数, brief=摘要",
    )


class TextToImageSearchRequest(BaseModel):
    """文搜图请求 —— 根据文字描述搜索图片"""

    query: str = Field(
        ...,
        min_length=1,
        max_length=500,
        description='搜索描述文本，例如"适合做 PPT 封面的科技感背景图"，1-500 字符',
    )
    max_results: int = Field(
        default=5,
        ge=1,
        le=10,
        description="返回结果数量，范围 1-10",
    )


# ==============================================================================
# 沙箱（Sandbox）请求模型
# ==============================================================================

class SandboxSessionRequest(BaseModel):
    """沙箱请求基类 —— 所有沙箱操作都需要 session_id 来关联沙箱实例。"""

    session_id: str = Field(
        ...,
        min_length=1,
        description="会话 ID，用于关联沙箱实例。同一 session_id 复用同一个沙箱",
    )


class BashExecRequest(SandboxSessionRequest):
    """Bash 命令执行请求"""

    command: str = Field(
        ...,
        min_length=1,
        description="要执行的 Bash 命令，支持多行",
    )


class FileReadRequest(SandboxSessionRequest):
    """文件读取请求"""

    file_path: str = Field(
        ...,
        min_length=1,
        description="沙箱中的文件绝对路径，如 /home/user/workspace/script.py",
    )


class FileWriteRequest(SandboxSessionRequest):
    """文件写入请求"""

    file_path: str = Field(
        ...,
        min_length=1,
        description="目标文件绝对路径，父目录不存在时自动创建",
    )
    content: str = Field(
        ...,
        description="文件内容，支持任意文本",
    )


class FileEditRequest(SandboxSessionRequest):
    """文件编辑请求 —— 字符串替换"""

    file_path: str = Field(
        ...,
        min_length=1,
        description="要编辑的文件路径",
    )
    old_string: str = Field(
        ...,
        min_length=1,
        description="需替换的原始文本，必须与文件内容完全匹配（含空格缩进）",
    )
    new_string: str = Field(
        ...,
        description="替换后的新文本",
    )


class FileListRequest(SandboxSessionRequest):
    """目录列表请求"""

    dir_path: str = Field(
        default="/home/user",
        description="目录路径，默认 /home/user",
    )
    depth: int = Field(
        default=1,
        ge=1,
        le=5,
        description="递归深度，默认 1",
    )


class FileRemoveRequest(SandboxSessionRequest):
    """文件删除请求"""

    file_path: str = Field(
        ...,
        min_length=1,
        description="要删除的文件或目录路径",
    )


class FileDownloadUrlRequest(SandboxSessionRequest):
    """下载链接生成请求"""

    file_path: str = Field(
        ...,
        min_length=1,
        description="需要生成下载链接的文件路径",
    )


class FileAppendRequest(SandboxSessionRequest):
    """文件追加写入请求 —— 用于 JSONL 等 append-only 场景（记忆 events/offload）"""

    file_path: str = Field(
        ...,
        min_length=1,
        description="目标文件路径，支持相对路径如 _workspace/events.jsonl",
    )
    content: str = Field(
        ...,
        description="追加内容（通常含末尾换行符）",
    )


class FileReadTailRequest(SandboxSessionRequest):
    """读取文件末尾 N 行 —— 用于 offload 摘要注入"""

    file_path: str = Field(
        ...,
        min_length=1,
        description="目标文件路径，支持相对路径如 _workspace/offload/offload.jsonl",
    )
    lines: int = Field(
        default=20,
        ge=1,
        le=1000,
        description="读取末尾行数，默认 20",
    )