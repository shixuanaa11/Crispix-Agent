"""
Provider 抽象基类 —— 定义所有搜索 Provider 的统一接口。

核心设计：
- SearchProvider(ABC): 所有 Provider 必须实现的抽象基类
- SearchResult / SearchResponse: 统一数据模型，唯一真身在 src/models/responses.py
  （本模块仅 re-export 保持兼容，避免 provider 层 import 发散）

新增 Provider 只需：
1. 继承 SearchProvider
2. 实现 name 属性
3. 实现 search() 方法
4. （可选）覆盖 search_web() —— 联网搜索语义与 search() 不同时
5. （可选）覆盖 health_check()
"""

from abc import ABC, abstractmethod

# 统一模型（唯一真身：src/models/responses.py）
from src.models.responses import SearchResultItem as SearchResult, SearchResponse


class SearchProvider(ABC):
    """
    搜索 Provider 抽象基类。

    所有 Provider 必须实现：
    - name: 唯一标识名称
    - search(): 异步搜索方法

    可选覆盖：
    - search_web(): 联网搜索统一入口（默认走 search()）
    - health_check(): 快速可用性检查（默认返回 True）
    """

    @property
    @abstractmethod
    def name(self) -> str:
        """Provider 唯一标识，如 'volcengine' / 'aliyun' / 'tavily'"""
        ...

    @abstractmethod
    async def search(self, query: str, max_results: int = 5) -> list[SearchResult]:
        """
        执行搜索，返回统一结果列表。

        参数：
        - query: 搜索关键词（或 URL，视 Provider 而定）
        - max_results: 最大返回条数

        返回：
        - list[SearchResult]: 统一格式的搜索结果
        """
        ...

    async def search_web(self, query: str, max_results: int = 5) -> list[SearchResult]:
        """
        联网搜索统一入口（链层降级遍历时调用）。

        默认实现直接走 search()；语义与 search() 不同的 Provider（如
        Firecrawl：search 是抓取 URL，联网搜索是 web_search）覆写此方法，
        链层无需 isinstance 分叉。
        """
        return await self.search(query, max_results)

    async def health_check(self) -> bool:
        """
        快速可用性检查，默认返回 True。

        子类可以覆盖，例如检查 API Key 是否有效。
        """
        return True
