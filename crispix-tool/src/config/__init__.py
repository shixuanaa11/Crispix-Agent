"""
配置模块 —— 集中管理 settings、cache、observability、prompt_loader。

统一导出，其他模块可直接通过 src.config 访问：
    from src.config import settings, cache, prompts
    from src.config.observability import setup_logging, search_requests
"""

from src.config.settings import settings
from src.config.cache import cache
from src.config.prompt_loader import AgentPrompt, PromptLoader, prompts

__all__ = [
    "settings",
    "cache",
    "AgentPrompt",
    "PromptLoader",
    "prompts",
]