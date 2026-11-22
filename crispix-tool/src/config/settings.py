"""
配置管理 —— 基于 pydantic-settings，所有配置项从 .env 文件和环境变量读取。

使用方式：
    from src.config.settings import settings
    print(settings.volcengine_api_key)

配置优先级：环境变量 > .env 文件 > 默认值
"""

from pathlib import Path

from dotenv import load_dotenv
from pydantic_settings import BaseSettings, SettingsConfigDict

# .env 优先于系统/IDE 注入的环境变量，避免 E2B_API_KEY 被旧值覆盖
load_dotenv(Path(__file__).resolve().parents[2] / ".env", override=True)


class Settings(BaseSettings):
    """
    全局配置单例。

    所有字段自动从 .env 文件和环境变量读取，支持类型校验。
    extra="ignore" 表示忽略 .env 中未定义的字段，避免误配置报错。
    """

    model_config = SettingsConfigDict(
        env_file=".env",            # 启动时自动加载 .env 文件
        env_file_encoding="utf-8",
        extra="ignore",             # 忽略未定义的字段
    )

    # ==========================================================================
    # 火山方舟（Volcengine Ark）—— 联网搜索
    # ==========================================================================
    volcengine_api_key: str = ""
    """火山方舟 API Key，在火山引擎控制台创建"""

    volcengine_model: str = "doubao-seed-2-1-pro-260628"
    """火山方舟模型名，支持任意 doubao 系列模型"""

    # ==========================================================================
    # 阿里云百炼（Alibaba Bailian）—— 以图搜图
    # ==========================================================================
    aliyun_api_key: str = ""
    """阿里云百炼 API Key"""

    aliyun_workspace_id: str = ""
    """阿里云百炼 Workspace ID，格式如 llm-xxxxxxxx"""

    aliyun_model: str = "qwen-vl-max"
    """阿里云模型名，图搜推荐 qwen-vl-max / qwen-vl-plus"""

    # ==========================================================================
    # Firecrawl —— 网页抓取
    # ==========================================================================
    firecrawl_api_key: str = ""
    """Firecrawl API Key，格式为 fc- 开头"""

    # ==========================================================================
    # Tavily —— 英文搜索兜底
    # ==========================================================================
    tavily_api_key: str = ""
    """Tavily API Key，格式为 tvly- 开头"""

    # ==========================================================================
    # 缓存
    # ==========================================================================
    cache_maxsize: int = 2000
    """缓存最大条目数，超出后 LRU 淘汰"""

    cache_ttl_seconds: int = 300
    """缓存 TTL，默认 300 秒（5 分钟）"""

    # ==========================================================================
    # 搜索限制（预留，当前未在代码中强制校验）
    # ==========================================================================
    search_max_per_session: int = 5
    """单次会话最大搜索次数"""

    fetch_max_per_session: int = 3
    """单次会话最大抓取次数"""

    # ==========================================================================
    # OpenTelemetry
    # ==========================================================================
    otel_exporter_endpoint: str = "http://localhost:4318/v1/traces"
    """OTLP Collector 端点，无 Jaeger 时可保持默认（不影响功能）"""

    # ==========================================================================
    # E2B 沙箱（Sandbox）—— 代码执行和文件操作
    # ==========================================================================
    e2b_api_key: str = ""
    """E2B API Key，从 E2B Dashboard 获取，格式为 e2b_ 开头"""

    sandbox_template: str = "base"
    """沙箱模板，默认 base（含 Python3、Node.js、常用工具）"""

    sandbox_timeout: int = 600
    """沙箱超时秒数，默认 10 分钟（记忆场景建议 ≥600）。Pro 用户最长 86400"""

    sandbox_cleanup_after: int = 7200
    """无活动后清理秒数，默认 2 小时（记忆场景建议 ≥7200）"""

    # ==========================================================================
    # 腾讯云 AGS 工作区（e2b-code-interpreter + COS 挂载）
    # ==========================================================================
    e2b_domain: str = "ap-guangzhou.tencentags.com"
    """腾讯云 AGS 域名，不要带 https://"""

    ags_template: str = "crispix"
    """控制台沙箱工具名称"""

    ags_cos_mount_name: str = "crispix"
    """COS 挂载配置名称"""

    ags_workspace_mount_path: str = "/mnt/cos"
    """沙箱内挂载路径，须与控制台一致"""

    ags_sandbox_timeout: int = 3600
    """AGS 沙箱实例超时（秒）"""

    ags_cleanup_after: int = 7200
    """AGS workspace 无活动后释放缓存（秒）"""


# 全局配置单例，其他模块通过此引用
settings = Settings()