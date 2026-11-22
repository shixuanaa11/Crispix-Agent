"""
响应模型 —— 定义所有 API 端点的 Pydantic 响应体。

所有模型自动生成 OpenAPI Schema，Feign 客户端可直接根据 Schema 反序列化。
"""

from pydantic import BaseModel
from typing import Optional


class SearchResultItem(BaseModel):
    """单条搜索结果"""

    title: str
    """结果标题"""

    url: str
    """结果链接"""

    snippet: str
    """结果摘要 / 正文片段"""

    source: str
    """来源 Provider 名称，如 'volcengine' / 'tavily' / 'firecrawl'"""

    score: Optional[float] = None
    """相关性分数（仅 Tavily 等支持评分的 Provider 有值）"""


class SearchResponse(BaseModel):
    """搜索接口统一响应"""

    results: list[SearchResultItem]
    """搜索结果列表（可能为空）"""

    provider_used: str
    """实际返回结果的 Provider 名称；
    全失败时为 'none'"""

    fallback_triggered: bool = False
    """是否触发了降级；
    True 表示主 Provider 失败，使用了备用 Provider"""

    latency_ms: float
    """端到端耗时（毫秒）；
    从请求进入 chain 到返回结果的耗时"""

    model_reply: str = ""
    """模型对搜索结果的文本总结（仅阿里云百炼图片搜索提供）。
    模型会从搜索结果中精选若干张图片，附带风格描述和适用场景推荐。"""


class FetchResponse(BaseModel):
    """网页抓取响应（预留，当前未使用）"""

    title: str
    """页面标题"""

    url: str
    """页面 URL"""

    content: str
    """页面正文内容"""

    branding: Optional[dict] = None
    """品牌设计参数（仅 branding 模式时有值）"""

    provider_used: str
    """实际抓取来源"""

    latency_ms: float
    """抓取耗时（毫秒）"""


# ==============================================================================
# 沙箱（Sandbox）响应模型
# ==============================================================================

class SandboxHealthResponse(BaseModel):
    """沙箱健康检查响应"""

    status: str
    """状态：ok"""

    cached_sessions: int
    """当前缓存的沙箱会话数量"""


class BashExecResponse(BaseModel):
    """Bash 命令执行响应"""

    exit_code: int
    """命令退出码，0 表示成功"""

    stdout: str
    """标准输出"""

    stderr: str
    """标准错误输出"""


class FileReadResponse(BaseModel):
    """文件读取响应"""

    success: bool
    """是否成功读取"""

    content: Optional[str] = None
    """文件内容，成功时返回"""

    file_path: Optional[str] = None
    """文件路径，成功时返回"""

    error: Optional[str] = None
    """错误信息，失败时返回"""


class FileWriteResponse(BaseModel):
    """文件写入响应"""

    success: bool
    """是否成功写入"""

    file_path: Optional[str] = None
    """文件路径，成功时返回"""

    error: Optional[str] = None
    """错误信息，失败时返回"""


class FileEditResponse(BaseModel):
    """文件编辑响应"""

    success: bool
    """是否编辑成功"""

    file_path: Optional[str] = None
    """文件路径"""

    error: Optional[str] = None
    """错误信息，失败时返回（含匹配失败原因）"""


class FileEntryItem(BaseModel):
    """单条文件/目录条目"""

    name: str
    """文件或目录名"""

    type: str
    """类型：file 或 directory"""

    path: str
    """完整路径"""


class FileListResponse(BaseModel):
    """目录列表响应"""

    success: bool
    """是否成功列出"""

    files: Optional[list[FileEntryItem]] = None
    """文件列表"""

    error: Optional[str] = None
    """错误信息"""


class FileRemoveResponse(BaseModel):
    """文件删除响应"""

    success: bool
    """是否删除成功"""

    file_path: Optional[str] = None
    """删除的文件路径"""

    error: Optional[str] = None
    """错误信息"""


class FileDownloadUrlResponse(BaseModel):
    """下载链接生成响应"""

    success: bool
    """是否成功生成"""

    url: Optional[str] = None
    """预签名下载 URL"""

    file_path: Optional[str] = None
    """文件路径"""

    error: Optional[str] = None
    """错误信息"""


class FileAppendResponse(BaseModel):
    """文件追加写入响应"""

    success: bool
    """是否成功追加"""

    file_path: Optional[str] = None
    """规范化后的文件路径"""

    error: Optional[str] = None
    """错误信息"""


class FileReadTailResponse(BaseModel):
    """文件末尾读取响应"""

    success: bool
    """是否成功读取"""

    content: Optional[str] = None
    """末尾 N 行内容（行之间 \\n 分隔，末尾带 \\n）"""

    lines: int = 0
    """实际返回的行数"""

    file_path: Optional[str] = None
    """规范化后的文件路径"""

    error: Optional[str] = None
    """错误信息"""