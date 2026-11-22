"""
搜索缓存 —— 基于 cachetools.TTLCache 的内存缓存。

特性：
- 最大 2000 条（由 settings.cache_maxsize 配置）
- 每条存活 300 秒 / 5 分钟（由 settings.cache_ttl_seconds 配置）
- 不引入 Redis，单服务部署足够
- LRU 策略：超出上限时淘汰最久未使用的条目
"""

from cachetools import TTLCache
from src.config.settings import settings

cache: TTLCache = TTLCache(
    maxsize=settings.cache_maxsize,
    ttl=settings.cache_ttl_seconds,
)