"""
依赖注入模块 —— 创建并缓存 Chain 实例，供 FastAPI Depends 使用。

设计原则：
- lru_cache(maxsize=1): 每个 Chain 只创建一次，单例模式
- 配置从 settings 读取，Provider 参数通过构造函数注入
- 所有 Provider 和 Chain 的构造在这里完成，route 层不感知实现细节

使用方式：
    @router.post("/web")
    async def web_search(chain: WebSearchChain = Depends(get_web_search_chain)):
        ...
"""

from functools import lru_cache
from src.config.settings import settings
from src.providers.aliyun import AliyunImageSearchProvider, AliyunTextToImageSearchProvider
from src.providers.firecrawl import FirecrawlProvider
from src.providers.tavily import TavilyProvider
from src.chains.web_search import WebSearchChain
from src.chains.image_search import ImageSearchChain
from src.chains.text_to_image_search import TextToImageSearchChain
from src.chains.fetch import FetchChain


# ==============================================================================
# WebSearchChain —— 文本搜索（Tavily 主 + Firecrawl 降级）
# ==============================================================================

@lru_cache(maxsize=1)
def get_web_search_chain() -> WebSearchChain:
    """
    创建文本搜索降级链。

    Provider 优先级（从高到低）：
    1. Tavily: 专为 AI Agent 设计的搜索 API，返回 title + url + snippet + score
    2. Firecrawl: 兜底，通过 Search API 返回 title + url + description

    失败时自动降级到下一个 Provider，全部失败返回空结果。
    """
    tavily = TavilyProvider(
        api_key=settings.tavily_api_key,
        search_depth="basic",
    )
    firecrawl = FirecrawlProvider(api_key=settings.firecrawl_api_key)

    return WebSearchChain(providers=[
        (tavily, 10.0),     # 优先级 1: 专为 AI 设计，速度快
        (firecrawl, 15.0),  # 优先级 2: 兜底，含网页抓取
    ])


# ==============================================================================
# ImageSearchChain —— 以图搜图
# ==============================================================================

@lru_cache(maxsize=1)
def get_image_search_chain() -> ImageSearchChain:
    """
    创建以图搜图降级链。

    当前仅包含阿里云百炼，超时 125s（与 SDK read 超时对齐，
    图片搜索含模型推理 + 网络搜索，实测约 54s，5s 不足以完成请求）。
    未来可扩展其他以图搜图 Provider（如 Bing Visual Search）。
    """
    aliyun = AliyunImageSearchProvider(
        api_key=settings.aliyun_api_key,
        workspace_id=settings.aliyun_workspace_id,
        model=settings.aliyun_model,
    )
    return ImageSearchChain(providers=[(aliyun, 125.0)])


# ==============================================================================
# FetchChain —— 网页抓取
# ==============================================================================

@lru_cache(maxsize=1)
def get_fetch_chain() -> FetchChain:
    """
    创建网页抓取降级链。

    Firecrawl 超时 10s，失败后 httpx 兜底（在 FetchChain 内部实现）。
    未来可扩展其他抓取 Provider（如 Jina Reader）。
    """
    firecrawl = FirecrawlProvider(api_key=settings.firecrawl_api_key)
    return FetchChain(providers=[(firecrawl, 10.0)])


# ==============================================================================
# TextToImageSearchChain —— 文搜图
# ==============================================================================

@lru_cache(maxsize=1)
def get_text_to_image_search_chain() -> TextToImageSearchChain:
    """
    创建文搜图降级链。

    当前仅包含阿里云百炼文搜图，超时 125s（与 SDK read 超时对齐，
    文搜图含模型推理 + 网络搜索，实测约 54s，5s 不足以完成请求）。
    未来可扩展其他文搜图 Provider（如 Bing Image Search）。
    """
    aliyun = AliyunTextToImageSearchProvider(
        api_key=settings.aliyun_api_key,
        workspace_id=settings.aliyun_workspace_id,
        model=settings.aliyun_model,
    )
    return TextToImageSearchChain(providers=[(aliyun, 125.0)])


# ==============================================================================
# 辅助函数 —— 健康检查用
# ==============================================================================

def get_all_providers() -> dict:
    """
    获取所有已创建的 Provider 实例（供健康检查 /ready 端点使用）。

    返回 dict[str, SearchProvider]，key 为 Provider 名称。
    """
    providers = {}

    # WebSearchChain 的所有 Provider
    chain = get_web_search_chain()
    for provider, _ in chain._providers:
        providers[provider.name] = provider

    # ImageSearchChain 的 Provider
    image_chain = get_image_search_chain()
    for provider, _ in image_chain._providers:
        providers[provider.name] = provider

    # TextToImageSearchChain 的 Provider
    text_to_image_chain = get_text_to_image_search_chain()
    for provider, _ in text_to_image_chain._providers:
        providers[provider.name] = provider

    # FetchChain 的 Provider
    fetch_chain = get_fetch_chain()
    for provider, _ in fetch_chain._providers:
        providers[provider.name] = provider

    return providers