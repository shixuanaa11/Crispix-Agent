"""
阿里云百炼联网搜索 Provider —— web_search + web_extractor 双工具。

基于 OpenAI SDK（AsyncOpenAI）调用阿里云百炼 Responses API 的 Compatible Mode 端点。
同时开启 web_search 和 web_extractor 两个工具：
- web_search: 搜索互联网，返回 URL + 标题 + 摘要
- web_extractor: 抓取搜索结果中网页的全文内容，替代 snippet

API 协议：
- 阿里云百炼提供 OpenAI 兼容的 Responses API，SDK 自动处理认证和序列化
- base_url 格式：https://{workspace_id}.cn-beijing.maas.aliyuncs.com/compatible-mode/v1
- 认证方式：通过 DASHSCOPE_API_KEY 作为 Bearer Token 传递

关键设计：
- AsyncOpenAI: 原生 async 调用，不阻塞事件循环
- max_retries=0: SDK 层不重试，由 chain 层统一控制
- 双工具合并：web_extractor 返回的全文按 URL 匹配覆盖 web_search 的 snippet

超时策略：
- connect=5.0s: 建立 TCP 连接超时
- read=60.0s: 读取响应超时（双工具调用含搜索 + 多个网页抓取，实测 30-60s）
- write=5.0s: 写入请求体超时
- pool=5.0s: 连接池获取超时
"""

import json
import structlog
import httpx
from openai import AsyncOpenAI
from src.providers.base import SearchProvider, SearchResult

logger = structlog.get_logger(__name__)


class AliyunWebSearchProvider(SearchProvider):
    """
    阿里云百炼联网搜索 Provider。

    使用 qwen 系列模型 + web_search + web_extractor 双工具进行互联网搜索。
    web_search 负责搜索，web_extractor 负责抓取搜索结果中网页的全文，
    最终返回的每个结果中 snippet 为完整网页正文（而非简短摘要）。

    使用示例：
        provider = AliyunWebSearchProvider(
            api_key="sk-xxx",
            workspace_id="llm-xxx",
            model="qwen3.7-plus",
        )
        results = await provider.search(query="苹果公司最新财报")
    """

    def __init__(self, api_key: str, workspace_id: str, model: str = "qwen3.7-plus"):
        self.client = AsyncOpenAI(
            base_url=f"https://{workspace_id}.cn-beijing.maas.aliyuncs.com/compatible-mode/v1",
            api_key=api_key,
            max_retries=0,
            timeout=httpx.Timeout(
                connect=5.0,
                read=60.0,   # web_search + web_extractor 双工具，实测 30-60s
                write=5.0,
                pool=5.0,
            ),
        )
        self.model = model
        self._api_key = api_key
        logger.info(
            "aliyun_web.provider.initialized",
            model=model,
            api_key_configured=bool(api_key),
        )

    @property
    def name(self) -> str:
        return "aliyun_web"

    async def search(self, query: str, max_results: int = 5) -> list[SearchResult]:
        """
        调用阿里云百炼 Responses API 进行联网搜索 + 网页抓取。

        流程：
        1. 同时开启 web_search 和 web_extractor 两个工具
        2. 百炼模型先调用 web_search 搜索，再调用 web_extractor 逐个抓取全文
        3. _extract 方法将 web_extractor 的全文按 URL 合并到 web_search 结果中
        """
        logger.info(
            "aliyun_web.search.start",
            model=self.model,
            query=query[:100],
        )

        try:
            resp = await self.client.responses.create(
                model=self.model,
                input=query,
                tools=[
                    {"type": "web_search"},
                    {"type": "web_extractor"},
                ],
            )

            # ── 原始响应结构诊断 ──
            logger.info(
                "aliyun_web.search.raw_resp",
                status=getattr(resp, "status", None),
                model=getattr(resp, "model", None),
                output_count=len(resp.output) if hasattr(resp, "output") else 0,
                output_types=[getattr(o, "type", type(o).__name__) for o in (resp.output or [])] if hasattr(resp, "output") else [],
            )

            results = self._extract(resp)
            logger.info(
                "aliyun_web.search.done",
                model=self.model,
                result_count=len(results),
            )
            return results

        except Exception as e:
            logger.error(
                "aliyun_web.search.failed",
                model=self.model,
                error=type(e).__name__,
                error_detail=str(e)[:200],
            )
            raise

    def _extract(self, resp) -> list[SearchResult]:
        """
        从 OpenAI Responses API 响应中提取并合并搜索结果。

        解析逻辑：
        1. 遍历 resp.output 列表
        2. web_search_call → 提取标题/URL/摘要，创建 SearchResult（snippet 为简短摘要）
        3. web_extractor_call → 按 URL 匹配，用全文覆盖对应结果的 snippet
        4. 如果 web_extractor 返回了搜索结果中没有的 URL，也单独添加
        """
        # ── 顶层结构诊断 ──
        top_attrs = [a for a in dir(resp) if not a.startswith("_")]
        logger.info(
            "aliyun_web.extract.resp_top",
            type=type(resp).__name__,
            attrs=top_attrs,
            output_count=len(resp.output) if hasattr(resp, "output") else 0,
            output_types=[getattr(item, "type", type(item).__name__) for item in (resp.output or [])] if hasattr(resp, "output") else [],
        )

        results = []

        for i, item in enumerate(resp.output or []):
            item_type = getattr(item, "type", None)
            item_attrs = [a for a in dir(item) if not a.startswith("_")]

            logger.info(
                "aliyun_web.extract.item",
                index=i,
                type=item_type,
                attrs=item_attrs,
            )

            if item_type == "web_search_call":
                data = item.output
                if isinstance(data, str):
                    data = json.loads(data)
                logger.info(
                    "aliyun_web.extract.web_search",
                    index=i,
                    data_type=type(data).__name__,
                    result_count=len(data) if data else 0,
                    first_item=json.dumps(data[0], ensure_ascii=False)[:500] if data else None,
                )
                for r in (data or []):
                    results.append(SearchResult(
                        title=r.get("title", ""),
                        url=r.get("url", r.get("link", "")),
                        snippet=r.get("snippet", ""),
                        source="aliyun_web",
                    ))

            elif item_type == "web_extractor_call":
                data = item.output
                if isinstance(data, str):
                    data = json.loads(data)
                logger.info(
                    "aliyun_web.extract.web_extractor",
                    index=i,
                    data_type=type(data).__name__,
                    result_count=len(data) if data else 0,
                    first_item=json.dumps(data[0], ensure_ascii=False)[:500] if data else None,
                )
                for r in (data or []):
                    extracted_url = r.get("url", "")
                    extracted_content = r.get("content", "")

                    if not extracted_content:
                        continue

                    # 按 URL 匹配，用全文覆盖已有结果的 snippet
                    matched = False
                    for existing in results:
                        if existing.url == extracted_url:
                            existing.snippet = extracted_content
                            matched = True
                            break

                    # 搜索结果中没有该 URL（web_extractor 额外抓取），追加
                    if not matched:
                        results.append(SearchResult(
                            title=r.get("title", ""),
                            url=extracted_url,
                            snippet=extracted_content,
                            source="aliyun_web",
                        ))

            else:
                # 未知类型，打日志帮助诊断
                logger.warning(
                    "aliyun_web.extract.unknown_type",
                    index=i,
                    type=item_type,
                    item_attrs=item_attrs,
                )

        logger.info(
            "aliyun_web.extract.done",
            parsed_result_count=len(results),
        )
        self._log_usage(resp)
        return results

    def _log_usage(self, resp) -> None:
        """记录 Token 用量和工具调用统计"""
        if not hasattr(resp, "usage") or not resp.usage:
            return

        logger.info(
            "aliyun_web.search.usage",
            input_tokens=getattr(resp.usage, "input_tokens", 0),
            output_tokens=getattr(resp.usage, "output_tokens", 0),
            total_tokens=getattr(resp.usage, "total_tokens", 0),
        )

        if hasattr(resp.usage, "x_tools") and resp.usage.x_tools:
            for tool_name, info in resp.usage.x_tools.items():
                logger.info(
                    "aliyun_web.search.tool_stats",
                    tool=tool_name,
                    count=info.get("count", 0),
                )

    async def health_check(self) -> bool:
        """检查 API Key 是否已配置"""
        return bool(self._api_key)