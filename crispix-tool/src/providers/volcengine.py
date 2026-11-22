"""
火山方舟 Provider —— 联网搜索。

基于 OpenAI SDK（AsyncOpenAI）调用火山方舟 Responses API。
使用 web_search 工具进行联网搜索，返回标题、URL、摘要。

关键设计：
- AsyncOpenAI: 原生 async 调用，不阻塞事件循环
- max_retries=0: SDK 层不重试，由 chain 层统一控制重试策略
- httpx.Timeout: 细分连接/读取/写入超时，避免模糊超时
- _BASE_URL: 火山方舟固定入口，不在配置文件中暴露

异常处理：
- 所有异常向上抛给 chain 层处理（RETRYABLE / FATAL 分类）
"""

import json
import structlog
import httpx
from openai import AsyncOpenAI
from src.providers.base import SearchProvider, SearchResult
from src.config.prompt_loader import prompts

# 火山方舟 Responses API 固定入口
_BASE_URL = "https://ark.cn-beijing.volces.com/api/v3"

logger = structlog.get_logger(__name__)


class VolcengineProvider(SearchProvider):
    """
    火山方舟联网搜索 Provider。

    使用 doubao 系列模型 + web_search 工具进行互联网搜索。
    通过 OpenAI 兼容协议调用，SDK 自动处理认证和序列化。
    """

    def __init__(self, api_key: str, model: str = "doubao-seed-2-1-pro"):
        self.client = AsyncOpenAI(
            base_url=_BASE_URL,
            api_key=api_key,
            max_retries=0,          # SDK 不重试，由 chain 层统一控制
            timeout=httpx.Timeout(
                connect=5.0,        # 建立连接超时
                read=45.0,          # 读取响应超时（模型推理+web_search，实测 30-45s）
                write=5.0,          # 写入请求超时
                pool=5.0,           # 连接池获取超时
            ),
        )
        self.model = model
        logger.info(
            "volcengine.provider.initialized",
            model=model,
            api_key_configured=bool(api_key),
        )

    @property
    def name(self) -> str:
        return "volcengine"

    async def search(self, query: str, max_results: int = 5) -> list[SearchResult]:
        """
        调用火山方舟 Responses API 进行联网搜索。

        流程：
        1. 从 prompts 加载器获取 web_search 的 system prompt
        2. 构造 user 消息（含 query 和 max_results）
        3. 调用 self.client.responses.create（async）
        4. 从响应中提取 web_search_call 结果
        """
        p = prompts.get("web_search")

        logger.info(
            "volcengine.search.start",
            model=self.model,
            query=query[:100],
            max_results=max_results,
        )

        try:
            resp = await self.client.responses.create(
                model=self.model,
                input=[
                    {"role": "system", "content": p.system},
                    {"role": "user", "content": p.user_template.format(
                        query=query, max_results=max_results
                    )},
                ],
                tools=[{"type": "web_search"}],
            )

            results = self._extract_results(resp)
            logger.info(
                "volcengine.search.done",
                model=self.model,
                result_count=len(results),
            )
            return results

        except Exception as e:
            logger.error(
                "volcengine.search.failed",
                model=self.model,
                error=type(e).__name__,
                error_detail=str(e)[:200],
            )
            raise

    def _extract_results(self, resp) -> list[SearchResult]:
        """
        从 OpenAI Responses API 响应中提取搜索结果。

        解析逻辑：
        1. 遍历 resp.output 列表
        2. 找到 type == "web_search_call" 的项
        3. 解析 item.output（可能是 dict 或 JSON string）
        4. 提取 title / url / snippet 字段
        """
        results = []
        for item in resp.output:
            if getattr(item, "type", None) == "web_search_call":
                data = item.output
                # 火山方舟可能返回 JSON string 而非 dict
                if isinstance(data, str):
                    data = json.loads(data)
                for r in (data or []):
                    results.append(SearchResult(
                        title=r.get("title", ""),
                        url=r.get("url", r.get("link", "")),
                        snippet=r.get("snippet", r.get("content", "")),
                        source="volcengine",
                    ))
        return results

    async def health_check(self) -> bool:
        """检查 API Key 是否已配置"""
        return bool(self.client.api_key)