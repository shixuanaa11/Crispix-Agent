"""
阿里云百炼 Provider —— 以图搜图 & 文搜图。

基于 OpenAI SDK（AsyncOpenAI）调用阿里云百炼 Responses API 的 Compatible Mode 端点。

包含两个 Provider：
1. AliyunImageSearchProvider —— 以图搜图（image_search 工具）
   输入图片 URL + 可选文字描述，返回视觉相似的图片列表
2. AliyunTextToImageSearchProvider —— 文搜图（web_search_image 工具）
   输入纯文本描述，返回互联网上相关的图片列表

API 协议：
- 阿里云百炼提供 OpenAI 兼容的 Responses API，SDK 自动处理认证和序列化
- base_url 格式：https://{workspace_id}.cn-beijing.maas.aliyuncs.com/compatible-mode/v1
- 其中 {workspace_id} 是百炼业务空间 ID，在控制台创建空间时获取
- 认证方式：通过 DASHSCOPE_API_KEY 作为 Bearer Token 传递

关键设计：
- AsyncOpenAI: 原生 async 调用，不阻塞事件循环，适合高并发场景
- max_retries=0: SDK 层不做重试，所有重试策略由 chain 层统一控制（便于统一日志和降级逻辑）
- httpx.Timeout: 细分连接/读取/写入/连接池四类超时，避免模糊超时导致排查困难
- base_url: 动态拼接 workspace_id，不在代码中硬编码，也不在配置文件中暴露完整端点

超时策略：
- connect=5.0s: 建立 TCP 连接的超时，涵盖 DNS 解析 + TCP 握手
- read=120.0s: 读取响应超时。图片搜索涉及模型推理 + 网络搜索，实测约 54s，放宽到 120s
- write=5.0s: 写入请求体超时，包含请求参数的 JSON 序列化
- pool=5.0s: 从连接池获取连接的超时，避免连接池耗尽时无限等待

异常处理：
- 所有异常在搜索方法中记录日志后重新抛出
- 上层 chain 根据异常类型判断 RETRYABLE 或 FATAL，决定是否降级到备用 Provider
"""

import json
import structlog
import httpx
from openai import AsyncOpenAI
from src.providers.base import SearchProvider, SearchResult

logger = structlog.get_logger(__name__)


class AliyunImageSearchProvider(SearchProvider):
    """
    阿里云百炼以图搜图 Provider。

    使用 qwen 系列模型（默认 qwen3.7-plus）配合 image_search 工具进行视觉相似图片搜索。
    模型接收用户上传的图片 URL 和可选文字描述，返回互联网上视觉相似的图片列表。

    通过 OpenAI 兼容协议调用百炼 Responses API，SDK 自动处理 HMAC 签名和请求序列化。
    响应中 output 数组包含多个 item，其中 image_search_call 类型的 item 携带搜索结果。

    使用示例：
        provider = AliyunImageSearchProvider(
            api_key="sk-xxx",
            workspace_id="llm-xxx",
            model="qwen3.7-plus",
        )
        results = await provider.search_by_url(
            image_url="https://example.com/photo.jpg",
            description="找相似风格的风景图",
        )
    """

    def __init__(self, api_key: str, workspace_id: str, model: str = "qwen3.7-plus"):
        """
        初始化阿里云百炼客户端。

        参数：
        - api_key: 百炼 API Key，在阿里云百炼控制台创建，格式为 sk-xxx
        - workspace_id: 百炼业务空间 ID，在控制台空间管理页面获取，格式为 llm-xxx
        - model: 模型名称，默认 qwen3.7-plus，支持 qwen3.7-plus / qwen-max 等
        """
        self.client = AsyncOpenAI(
            base_url=f"https://{workspace_id}.cn-beijing.maas.aliyuncs.com/compatible-mode/v1",
            api_key=api_key,
            max_retries=0,          # SDK 不重试，由 chain 层统一控制
            timeout=httpx.Timeout(
                connect=60.0,        # 建立 TCP 连接超时（含 DNS 解析 + TCP 握手）
                read=120.0,         # 读取响应超时（图片搜索含模型推理 + 网络搜索，实测 ~54s）
                write=5.0,          # 写入请求体超时（含图片 URL 的 JSON 序列化）
                pool=5.0,           # 从连接池获取连接的超时
            ),
        )
        self.model = model

    @property
    def name(self) -> str:
        """Provider 唯一标识，在日志和降级决策中用于区分不同 Provider。"""
        return "aliyun"

    async def search_by_url(
        self,
        image_url: str,
        description: str = "",
        max_results: int = 10,
    ) -> tuple[list[SearchResult], str]:
        """
        以图搜图核心方法。

        参数：
        - image_url: 图片公网 URL，必须是可公网访问的 HTTP/HTTPS 地址，
                     不支持本地路径或 base64，需提前上传到 OSS 或其他图床
        - description: 可选的文字描述，用于辅助搜索更精准。
                       例如 "找相似风格的风景图"、"找类似设计的海报" 等
        - max_results: 期望返回的最大结果数，实际返回条数由模型决定

        返回：
        - (results, model_reply): 搜索图片列表 + 模型推荐文本
        """
        # 构建文字描述，默认值确保模型有明确搜索意图
        desc = description or "找与这张图片视觉相似的图片"

        logger.info(
            "aliyun.image_search.start",
            model=self.model,
            image_url=image_url[:100],      # 截断 URL 避免日志过长
            description=desc[:50],          # 截断描述避免日志过长
        )

        try:
            # 调用百炼 Responses API，使用 image_search 工具
            # input 格式：{"role": "user", "content": [...]}
            # content 数组顺序：先 input_text 提供搜索意图，再 input_image 提供视觉参考
            resp = await self.client.responses.create(
                model=self.model,
                input=[{"role": "user", "content": [
                    {"type": "input_text", "text": desc},
                    {"type": "input_image", "image_url": image_url},
                ]}],
                tools=[{"type": "image_search"}],
            )

            results, model_reply = self._extract_results(resp)
            logger.info(
                "aliyun.image_search.done",
                model=self.model,
                result_count=len(results),
                model_reply_length=len(model_reply),
            )
            return results, model_reply

        except Exception as e:
            logger.error(
                "aliyun.image_search.failed",
                model=self.model,
                error=type(e).__name__,         # 异常类型名，如 TimeoutError
                error_detail=str(e)[:200],      # 异常详情截断，避免日志爆炸
            )
            raise  # 重新抛出，由上层 chain 统一处理降级和重试

    async def search(self, query: str, max_results: int = 10) -> tuple[list[SearchResult], str]:
        """
        兼容基类 SearchProvider.search() 接口。

        在此 Provider 中，query 参数被解释为图片 URL，直接委托给 search_by_url()。
        这是为了满足基类抽象方法的要求，使 AliyunImageSearchProvider 可以无缝接入
        ImageSearchChain 的降级链中。

        返回：
        - (results, model_reply): 搜索结果列表和模型推荐文本
        """
        return await self.search_by_url(query, max_results=max_results)

    def _extract_results(self, resp) -> tuple[list[SearchResult], str]:
        """
        从 OpenAI Responses API 响应中提取以图搜图结果和模型推荐文本。

        响应结构说明：
        - resp.output 是一个列表，包含多个 item
        - 每个 item 有 type 字段，标识其类型：
          - "image_search_call": 工具调用结果，携带搜索到的图片列表
          - "message": 模型的文本回复（通常紧随工具调用之后）
        - item.output 可能是 dict 或 JSON 字符串，需要兼容处理
        - 每张图片包含 title（标题）和 url（图片链接）字段

        解析逻辑：
        1. 遍历 resp.output 列表
        2. 找到 type == "image_search_call" 的 item，提取图片列表
        3. 提取 resp.output_text 作为模型推荐文本（精选推荐 + 风格描述 + 场景建议）
        4. 最后调用 _log_usage 记录 Token 用量和工具调用统计

        返回：
        - (results, model_reply): 搜索结果列表和模型推荐文本
        """
        results = []
        for item in resp.output:
            if getattr(item, "type", None) == "image_search_call":
                data = item.output
                # 百炼可能返回 JSON string 而非 dict，需要兼容反序列化
                if isinstance(data, str):
                    data = json.loads(data)
                # 遍历图片列表，提取每条结果
                for r in (data or []):
                    results.append(SearchResult(
                        title=r.get("title", ""),
                        url=r.get("url", ""),
                        snippet="",             # 以图搜图通常没有文字摘要
                        source="aliyun",
                    ))

        # 提取模型推荐文本 —— 模型从搜索结果中精选图片并附带风格描述
        model_reply = getattr(resp, "output_text", "") or ""
        self._log_usage(resp)
        return results, model_reply

    def _log_usage(self, resp) -> None:
        """
        记录 API 调用的 Token 用量和工具调用统计。

        Token 用量包括：
        - input_tokens: 输入 Token 数（图片编码 + 文字描述）
        - output_tokens: 输出 Token 数（搜索结果 + 模型回复）
        - total_tokens: 输入 + 输出合计

        工具调用统计（x_tools）：
        - 百炼 API 在 resp.usage.x_tools 中返回每个工具的调用次数
        - 例如 {"image_search": {"count": 1}} 表示 image_search 工具被调用了 1 次
        - 帮助监控工具使用频率，评估成本
        """
        if not hasattr(resp, "usage") or not resp.usage:
            return

        logger.info(
            "aliyun.image_search.usage",
            input_tokens=getattr(resp.usage, "input_tokens", 0),
            output_tokens=getattr(resp.usage, "output_tokens", 0),
            total_tokens=getattr(resp.usage, "total_tokens", 0),
        )

        if hasattr(resp.usage, "x_tools") and resp.usage.x_tools:
            for tool_name, info in resp.usage.x_tools.items():
                logger.info(
                    "aliyun.image_search.tool_stats",
                    tool=tool_name,
                    count=info.get("count", 0),
                )

    async def health_check(self) -> bool:
        """
        快速可用性检查。

        当前仅检查 API Key 是否已配置（非空）。
        未来可扩展为发送轻量请求，验证 API Key 是否有效。
        """
        return bool(self.client.api_key)


class AliyunTextToImageSearchProvider(SearchProvider):
    """
    阿里云百炼文搜图 Provider。

    使用 qwen 系列模型（默认 qwen3.7-plus）配合 web_search_image 工具，
    根据用户的文字描述从互联网搜索相关图片。

    与以图搜图（AliyunImageSearchProvider）的关键区别：
    - 工具：web_search_image（而非 image_search）
    - 输入：纯文本字符串（而非图片 URL + 文字描述）
    - 响应 item type：web_search_image_call（而非 image_search_call）
    - search 方法：直接接受文字查询，语义与基类一致

    使用示例：
        provider = AliyunTextToImageSearchProvider(
            api_key="sk-xxx",
            workspace_id="llm-xxx",
            model="qwen3.7-plus",
        )
        results = await provider.search(
            query="帮我找一张适合做 PPT 封面的科技感背景图",
        )
    """

    def __init__(self, api_key: str, workspace_id: str, model: str = "qwen3.7-plus"):
        """
        初始化阿里云百炼文搜图客户端。

        参数：
        - api_key: 百炼 API Key，在阿里云百炼控制台创建，格式为 sk-xxx
        - workspace_id: 百炼业务空间 ID，在控制台空间管理页面获取，格式为 llm-xxx
        - model: 模型名称，默认 qwen3.7-plus，支持 qwen3.7-plus / qwen-max 等
        """
        self.client = AsyncOpenAI(
            base_url=f"https://{workspace_id}.cn-beijing.maas.aliyuncs.com/compatible-mode/v1",
            api_key=api_key,
            max_retries=0,          # SDK 不重试，由 chain 层统一控制
            timeout=httpx.Timeout(
                connect=5.0,        # 建立 TCP 连接超时（含 DNS 解析 + TCP 握手）
                read=120.0,         # 读取响应超时（文搜图含模型推理 + 网络搜索，实测 ~54s）
                write=5.0,          # 写入请求体超时（含查询文本的 JSON 序列化）
                pool=5.0,           # 从连接池获取连接的超时
            ),
        )
        self.model = model

    @property
    def name(self) -> str:
        """Provider 唯一标识，在日志和降级决策中用于区分不同 Provider。"""
        return "aliyun-text-to-image"

    async def search(self, query: str, max_results: int = 10) -> tuple[list[SearchResult], str]:
        """
        根据文字描述搜索图片。

        参数：
        - query: 搜索描述文本，例如 "适合做 PPT 封面的科技感背景图"、"可爱的猫咪照片" 等
        - max_results: 期望返回的最大结果数，实际返回条数由模型决定

        返回：
        - (results, model_reply): 搜索结果列表和模型推荐文本
        """
        logger.info(
            "aliyun.text_to_image_search.start",
            model=self.model,
            query=query[:100],          # 截断查询避免日志过长
        )

        try:
            # 调用百炼 Responses API，使用 web_search_image 工具
            # 与以图搜图不同，文搜图的 input 是纯文本字符串，不需要 content 数组
            resp = await self.client.responses.create(
                model=self.model,
                input=query,
                tools=[{"type": "web_search_image"}],
            )

            results, model_reply = self._extract_results(resp)
            logger.info(
                "aliyun.text_to_image_search.done",
                model=self.model,
                result_count=len(results),
                model_reply_length=len(model_reply),
            )
            return results, model_reply

        except Exception as e:
            logger.error(
                "aliyun.text_to_image_search.failed",
                model=self.model,
                error=type(e).__name__,         # 异常类型名，如 TimeoutError
                error_detail=str(e)[:200],      # 异常详情截断，避免日志爆炸
            )
            raise  # 重新抛出，由上层 chain 统一处理降级和重试

    def _extract_results(self, resp) -> tuple[list[SearchResult], str]:
        """
        从 OpenAI Responses API 响应中提取文搜图结果和模型推荐文本。

        响应结构说明：
        - resp.output 是一个列表，包含多个 item
        - 每个 item 有 type 字段，标识其类型：
          - "web_search_image_call": 工具调用结果，携带搜索到的图片列表
          - "message": 模型的文本回复（通常紧随工具调用之后）
        - item.output 可能是 dict 或 JSON 字符串，需要兼容处理
        - 每张图片包含 title（标题）和 url（图片链接）字段

        解析逻辑：
        1. 遍历 resp.output 列表
        2. 找到 type == "web_search_image_call" 的 item，提取图片列表
        3. 提取 resp.output_text 作为模型推荐文本（精选推荐 + 风格描述 + 场景建议）
        4. 最后调用 _log_usage 记录 Token 用量和工具调用统计

        返回：
        - (results, model_reply): 搜索结果列表和模型推荐文本
        """
        results = []
        for item in resp.output:
            if getattr(item, "type", None) == "web_search_image_call":
                data = item.output
                # 百炼可能返回 JSON string 而非 dict，需要兼容反序列化
                if isinstance(data, str):
                    data = json.loads(data)
                # 遍历图片列表，提取每条结果
                for r in (data or []):
                    results.append(SearchResult(
                        title=r.get("title", ""),
                        url=r.get("url", ""),
                        snippet="",             # 文搜图通常没有文字摘要
                        source="aliyun",
                    ))

        # 提取模型推荐文本 —— 模型从搜索结果中精选图片并附带风格描述
        model_reply = getattr(resp, "output_text", "") or ""
        self._log_usage(resp)
        return results, model_reply

    def _log_usage(self, resp) -> None:
        """
        记录 API 调用的 Token 用量和工具调用统计。

        Token 用量包括：
        - input_tokens: 输入 Token 数（查询文本）
        - output_tokens: 输出 Token 数（搜索结果 + 模型回复）
        - total_tokens: 输入 + 输出合计

        工具调用统计（x_tools）：
        - 百炼 API 在 resp.usage.x_tools 中返回每个工具的调用次数
        - 例如 {"web_search_image": {"count": 1}} 表示 web_search_image 工具被调用了 1 次
        - 帮助监控工具使用频率，评估成本
        """
        if not hasattr(resp, "usage") or not resp.usage:
            return

        logger.info(
            "aliyun.text_to_image_search.usage",
            input_tokens=getattr(resp.usage, "input_tokens", 0),
            output_tokens=getattr(resp.usage, "output_tokens", 0),
            total_tokens=getattr(resp.usage, "total_tokens", 0),
        )

        if hasattr(resp.usage, "x_tools") and resp.usage.x_tools:
            for tool_name, info in resp.usage.x_tools.items():
                logger.info(
                    "aliyun.text_to_image_search.tool_stats",
                    tool=tool_name,
                    count=info.get("count", 0),
                )

    async def health_check(self) -> bool:
        """
        快速可用性检查。

        当前仅检查 API Key 是否已配置（非空）。
        未来可扩展为发送轻量请求，验证 API Key 是否有效。
        """
        return bool(self.client.api_key)