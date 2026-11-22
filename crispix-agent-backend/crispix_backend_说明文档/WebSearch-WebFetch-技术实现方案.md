# Crispix Agent — WebSearch + WebFetch 技术实现方案

**版本：v1.0 | 日期：2026-06-24 | 对应方案版本：Crispix-Agent-通用工具增强方案 v1.4**

---

## 目录

1. [技术选型与理由](#1-技术选型与理由)
2. [架构总览](#2-架构总览)
3. [WebSearchTool — 基于阿里云 AI 搜索开放平台](#3-websearchtool--基于阿里云-ai-搜索开放平台)
4. [WebFetchTool — 基于 Firecrawl](#4-webfetchtool--基于-firecrawl)
5. [与图像 Agent 场景的深度适配](#5-与图像-agent-场景的深度适配)
6. [集成到 ReAct/Plan-Solve 循环](#6-集成到-reactplan-solve-循环)
7. [成本估算](#7-成本估算)
8. [配置文件模板](#8-配置文件模板)

---

## 1. 技术选型与理由

### 1.1 选型矩阵

| 维度 | WebSearch | WebFetch |
|------|-----------|----------|
| **主力方案** | 阿里云 AI 搜索开放平台 | Firecrawl |
| **备选** | Tavily | 自建 Jsoup 解析 |
| **API 地址** | `{实例}.opensearch.aliyuncs.com` | `api.firecrawl.dev/v2/scrape` |
| **认证** | Bearer API-KEY | Bearer API-KEY |
| **成本** | 按量付费，约¥0.5/次 | 免费 1,000 credits/月，$83/100k |

### 1.2 为什么这个组合适合图像 Agent

**阿里云 AI 搜索（WebSearch）的选择理由：**

- **中文优先**：Crispix 的用户以中文为主，搜索"赛博朋克海报配色""618 电商 banner 尺寸"等场景，阿里云的搜索索引天然优于 Google 后端方案
- **生态一致**：已用阿里云百炼（LLM）、阿里云 RDS（MySQL）、阿里云 Redis，再加一个 OpenSearch 产品零额外账号成本
- **内置 Query 改写**：`query_rewrite: true` 用百炼模型自动扩展检索词——用户搜"科技感海报"，API 内部扩展为"科技感 海报 设计 配色 排版 参考"，结果质量显著优于原词搜索
- **Snippet vs Summary 两档**：`snippet` 模式亚秒级返回，适合规划阶段快速扫一眼；`summary` 模式用大模型生成详细摘要，适合深度参考阶段

**Firecrawl（WebFetch）的选择理由：**

- **JS 渲染能力**：Dribbble、Behance、小红书网页版等设计参考站大量依赖 JS 渲染，传统 `Jsoup`/`HttpURLConnection` 直接抓不到内容。Firecrawl 自带无头 Chrome，支持 `actions`（点击、滚动、等待），能拿到渲染后的页面
- **Branding 格式**：专为设计场景设计——传入一个品牌官网 URL，Firecrawl 自动提取颜色方案、字体、Logo URL、排版参数。这对图像 Agent 来说是可以直接喂给 SeedDream 的结构化参考数据
- **Schema 提取**：定义 JSON Schema（如 `{image_count, color_palette, style_keywords}`），Firecrawl 从网页中提取结构化设计参数，不用 LLM 自己从整页 Markdown 里翻
- **清洁 Markdown**：去掉导航栏、广告、侧边栏，只留正文。Agent 读到的是"设计要点摘要"而非"全站 HTML dump"

### 1.3 不适用的方案

| 方案 | 不选的原因 |
|------|-----------|
| Tavily | 适合英文搜索，中文覆盖无承诺；成本 $800/100k 远超阿里云 |
| 自建 Jsoup | 无法处理 JS 渲染页面，Dribbble/Behance 完全不可用 |
| 自建 SearXNG | 需维护服务，搜索质量不可控，中文覆盖差 |
| Puppeteer 自建 | 运维成本高，功能不如 Firecrawl 开箱即用 |

---

## 2. 架构总览

```
┌──────────────────────────────────────────────────────────────────┐
│                         Crispix Agent                             │
│                                                                  │
│  think() → act()                                                 │
│    │         │                                                   │
│    │         ├─ WebSearchTool ──→ AliyunSearchClient              │
│    │         │                    │→ POST /v3/openapi/.../       │
│    │         │                    │   ops-web-search-001          │
│    │         │                    └→ 阿里云 OpenSearch            │
│    │         │                                                   │
│    │         └─ WebFetchTool  ──→ FirecrawlClient                │
│    │                              │→ POST /v2/scrape             │
│    │                              └→ Firecrawl API               │
│    │                                                             │
│    └─ ToolOutput（统一返回协议）                                   │
│         ├── llmResult:  精简摘要（已经过截断保护）                  │
│         ├── ssePayload: 完整结构化数据（前端展示用）                │
│         └── sseEventType: web_search / web_fetch                 │
└──────────────────────────────────────────────────────────────────┘
```

**设计原则：** 两个工具的输出都经过截断保护（WebSearch 单条 ≤500 字，WebFetch 全页 ≤8,000 字），防止撑爆 LLM 上下文。完整数据通过 SSE payload 传给前端，Agent 上下文只保留摘要。

---

## 3. WebSearchTool — 基于阿里云 AI 搜索开放平台

### 3.1 API 速查

| 项目 | 值 |
|------|-----|
| **服务 ID** | `ops-web-search-001` |
| **Endpoint** | `POST https://{实例}-hangzhou.opensearch.aliyuncs.com/v3/openapi/workspaces/{workspace}/web-search/ops-web-search-001` |
| **Auth** | `Authorization: Bearer {API-KEY}` |
| **QPS** | 3 次/秒（可工单提额） |
| **控制台** | https://opensearch.console.aliyun.com/ |

### 3.2 请求参数

| 参数 | 类型 | 必填 | 说明 | 默认值 |
|------|------|------|------|--------|
| `query` | String | 是 | 搜索词 | — |
| `top_k` | Integer | 否 | 返回条数 | 5 |
| `query_rewrite` | Boolean | 否 | LLM 改写查询 | true |
| `content_type` | String | 否 | `snippet` / `summary` | snippet |
| `history` | List | 否 | 对话历史（辅助改写） | null |

### 3.3 响应结构

```json
{
  "result": {
    "search_result": [
      {
        "title": "科技蓝配色方案 | 设计灵感",
        "link": "https://example.com/tech-blue",
        "snippet": "科技蓝搭配霓虹光效，适合赛博朋克风格海报...",
        "content": "完整内容（content_type=summary 时返回）",
        "position": 1
      }
    ]
  },
  "usage": {
    "search_count": 1,
    "rewrite_model": { "input_tokens": 100, "output_tokens": 50, "total_tokens": 150 },
    "filter_model":  { "input_tokens": 500, "output_tokens": 200, "total_tokens": 700 }
  }
}
```

### 3.4 AliyunSearchClient 实现

```java
// com.crispix.search.AliyunSearchClient
package com.crispix.search;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.Data;
import lombok.extern.slf4j.Slf4j;
import okhttp3.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.util.List;
import java.util.concurrent.*;

@Slf4j
@Component
public class AliyunSearchClient {

    private final OkHttpClient httpClient;
    private final ObjectMapper objectMapper;
    private final String host;
    private final String apiKey;
    private final String workspaceName;
    private final Semaphore rateLimiter;   // QPS 限流

    public AliyunSearchClient(
            @Value("${aliyun.search.host}") String host,
            @Value("${aliyun.search.api-key}") String apiKey,
            @Value("${aliyun.search.workspace:default}") String workspaceName,
            ObjectMapper objectMapper) {

        this.host = host;
        this.apiKey = apiKey;
        this.workspaceName = workspaceName;
        this.objectMapper = objectMapper;
        this.httpClient = new OkHttpClient.Builder()
                .connectTimeout(5, TimeUnit.SECONDS)
                .readTimeout(20, TimeUnit.SECONDS)
                .writeTimeout(5, TimeUnit.SECONDS)
                .build();
        this.rateLimiter = new Semaphore(3);  // 3 QPS
    }

    public AliyunSearchResponse search(String query, int topK, String contentMode,
                                        List<HistoryMessage> history) throws IOException {
        // QPS 限流
        try {
            if (!rateLimiter.tryAcquire(5, TimeUnit.SECONDS)) {
                throw new SearchException("搜索请求过多，请稍后重试");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new SearchException("搜索被中断");
        }

        try {
            String url = String.format(
                "https://%s/v3/openapi/workspaces/%s/web-search/ops-web-search-001",
                host, workspaceName
            );

            SearchRequest req = new SearchRequest();
            req.setQuery(query);
            req.setTopK(Math.min(topK, 10));
            req.setQueryRewrite(true);          // 阿里云特色：LLM 自动改写
            req.setContentType(contentMode);
            req.setHistory(history);

            String json = objectMapper.writeValueAsString(req);

            Request httpReq = new Request.Builder()
                .url(url)
                .post(RequestBody.create(json, MediaType.parse("application/json")))
                .addHeader("Content-Type", "application/json")
                .addHeader("Authorization", "Bearer " + apiKey)
                .build();

            try (Response response = httpClient.newCall(httpReq).execute()) {
                String body = response.body() != null ? response.body().string() : "";

                if (!response.isSuccessful()) {
                    log.error("搜索 API 错误: HTTP {} body={}", response.code(), body);
                    throw new SearchException("搜索请求失败: HTTP " + response.code());
                }

                AliyunSearchResponse result = objectMapper.readValue(body, AliyunSearchResponse.class);

                if (result.getCode() != null && !result.getCode().isEmpty()) {
                    log.warn("搜索业务错误: code={} message={}", result.getCode(), result.getMessage());
                    throw new SearchException("搜索失败: " + result.getMessage());
                }

                log.debug("搜索成功: query={} results={}",
                    query, result.getResult() != null
                        ? result.getResult().getSearchResult().size() : 0);

                return result;
            }
        } finally {
            // 1 秒后释放许可（令牌桶）
            CompletableFuture.delayedExecutor(1, TimeUnit.SECONDS)
                .execute(() -> rateLimiter.release());
        }
    }

    // ========== 请求/响应模型 ==========

    @Data
    static class SearchRequest {
        @JsonProperty("query")       private String query;
        @JsonProperty("top_k")       private int topK = 5;
        @JsonProperty("query_rewrite") private boolean queryRewrite = true;
        @JsonProperty("content_type")  private String contentType = "snippet";
        @JsonProperty("history")       private List<HistoryMessage> history;
    }
}

@Data
class HistoryMessage {
    @JsonProperty("role")    private String role;     // user / assistant / system
    @JsonProperty("content") private String content;
}

@Data
class AliyunSearchResponse {
    @JsonProperty("result")     private SearchResultWrapper result;
    @JsonProperty("usage")      private SearchUsage usage;
    @JsonProperty("request_id") private String requestId;
    @JsonProperty("code")       private String code;
    @JsonProperty("message")    private String message;
}

@Data
class SearchResultWrapper {
    @JsonProperty("search_result") private List<SearchDocument> searchResult;
}

@Data
class SearchDocument {
    @JsonProperty("title")    private String title;
    @JsonProperty("link")     private String link;
    @JsonProperty("snippet")  private String snippet;
    @JsonProperty("content")  private String content;
    @JsonProperty("position") private Integer position;
}

@Data
class SearchUsage {
    @JsonProperty("search_count")  private Integer searchCount;
    @JsonProperty("rewrite_model") private TokenUsage rewriteModel;
    @JsonProperty("filter_model")  private TokenUsage filterModel;

    @Data
    public static class TokenUsage {
        @JsonProperty("input_tokens")  private int inputTokens;
        @JsonProperty("output_tokens") private int outputTokens;
        @JsonProperty("total_tokens")  private int totalTokens;
    }
}

class SearchException extends RuntimeException {
    public SearchException(String msg) { super(msg); }
    public SearchException(String msg, Throwable cause) { super(msg, cause); }
}
```

### 3.5 WebSearchTool（工具层）

```java
// com.crispix.tool.search.WebSearchTool
@Slf4j
@Component
public class WebSearchTool extends BaseTool {

    private final AliyunSearchClient searchClient;

    @Override
    public String getName() { return "web_search"; }

    @Override
    public String getDescription() {
        return """
            在互联网上搜索设计参考、技术文档和最新信息。

            参数:
              - query: 搜索关键词（必填）。建议用精准词如 "赛博朋克海报配色方案"
              - max_results: 返回条数（默认 5，最大 10）
              - content_mode: "snippet" 快速摘要 / "summary" 详细摘要（默认 snippet）

            典型用法:
              - 搜索设计参考: "极简风电商 banner 设计 参考"
              - 搜索技术参数: "Stable Diffusion 电商产品精修 参数推荐"
              - 搜索风格灵感: "2026 年 UI 设计趋势 配色"

            返回: 每条含标题、URL、摘要内容。
            """;
    }

    @Override
    public ToolOutput execute(Map<String, Object> params) {
        String query = (String) params.get("query");
        int maxResults = Math.min(
            ((Number) params.getOrDefault("max_results", 5)).intValue(), 10);
        String contentMode = (String) params.getOrDefault("content_mode", "snippet");

        if (query == null || query.isBlank()) {
            return ToolOutput.failed("缺少必填参数 query");
        }
        if (!List.of("snippet", "summary").contains(contentMode)) {
            return ToolOutput.failed("content_mode 仅支持 snippet 或 summary");
        }

        try {
            AliyunSearchResponse response = searchClient.search(query, maxResults, contentMode, null);
            List<SearchDocument> docs = response.getResult() != null
                ? response.getResult().getSearchResult() : List.of();

            // 构建 LLM 可读结果（已截断保护）
            StringBuilder sb = new StringBuilder();
            sb.append(String.format("搜索 \"%s\"，找到 %d 条结果:\n\n", query, docs.size()));

            List<Map<String, Object>> results = new ArrayList<>();
            for (int i = 0; i < docs.size(); i++) {
                SearchDocument d = docs.get(i);
                String content = d.getContent() != null ? d.getContent() : d.getSnippet();
                if (content != null && content.length() > 400) {
                    content = content.substring(0, 400) + "...";
                }

                sb.append(String.format("%d. [%s](%s)\n   %s\n\n",
                    i + 1, d.getTitle(), d.getLink(),
                    content != null ? content : "(无摘要)"));

                results.add(Map.of("index", i + 1, "title", d.getTitle(),
                    "url", d.getLink(), "content", content));
            }

            if (docs.isEmpty()) {
                sb.append("未找到相关结果。请尝试更具体的关键词。");
            }

            Map<String, Object> payload = new LinkedHashMap<>();
            payload.put("query", query);
            payload.put("results", results);

            return ToolOutput.builder()
                .llmResult(sb.toString())
                .sseEventType("web_search")
                .ssePayload(payload)
                .build();

        } catch (SearchException e) {
            return ToolOutput.failed("搜索失败: " + e.getMessage());
        } catch (Exception e) {
            log.error("WebSearch 未知异常: query={}", query, e);
            return ToolOutput.failed("搜索服务暂时不可用，请稍后重试");
        }
    }
}
```

---

## 4. WebFetchTool — 基于 Firecrawl

### 4.1 API 速查

| 项目 | 值 |
|------|-----|
| **Endpoint** | `POST https://api.firecrawl.dev/v2/scrape` |
| **Auth** | `Authorization: Bearer fc-{API-KEY}` |
| **关键参数** | `url`, `formats`, `actions`, `extract` |
| **控制台** | https://firecrawl.dev/app |

### 4.2 对图像 Agent 最有价值的参数组合

```
// 场景 1: 抓取设计参考文章，提取 Markdown
formats: ["markdown", "summary"]
→ 拿到清洁正文 + AI 摘要，LLM 快速理解设计要点

// 场景 2: 提取参考页面的品牌设计参数（Firecrawl 独家）
formats: ["branding"]
→ 自动提取颜色方案、字体、Logo URL
→ 喂给 SeedDream 作为风格参考

// 场景 3: 从设计博客提取结构化信息
formats: [{"type": "json", "schema": {
  "type": "object",
  "properties": {
    "style_keywords": {"type": "array", "items": {"type": "string"}},
    "color_scheme":   {"type": "array", "items": {"type": "string"}},
    "design_tips":    {"type": "array", "items": {"type": "string"}}
  }
}}]
→ 直接拿到结构化设计参数，不需要 LLM 二次解析
```

### 4.3 FirecrawlClient 实现

```java
// com.crispix.search.FirecrawlClient
package com.crispix.search;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.Data;
import lombok.extern.slf4j.Slf4j;
import okhttp3.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

@Slf4j
@Component
public class FirecrawlClient {

    private final OkHttpClient httpClient;
    private final ObjectMapper objectMapper;
    private final String apiKey;
    private final String apiUrl;

    public FirecrawlClient(
            @Value("${firecrawl.api-key}") String apiKey,
            @Value("${firecrawl.api-url:https://api.firecrawl.dev}") String apiUrl,
            ObjectMapper objectMapper) {

        this.apiKey = apiKey;
        this.apiUrl = apiUrl;
        this.objectMapper = objectMapper;
        this.httpClient = new OkHttpClient.Builder()
                .connectTimeout(10, TimeUnit.SECONDS)
                .readTimeout(60, TimeUnit.SECONDS)   // Firecrawl 可能需要 JS 渲染，给够时间
                .writeTimeout(10, TimeUnit.SECONDS)
                .build();
    }

    /**
     * 抓取网页内容，返回清洁 Markdown + 元数据。
     */
    public FirecrawlResponse scrapeMarkdown(String url) throws IOException {
        String body = objectMapper.writeValueAsString(Map.of(
            "url", url,
            "formats", List.of("markdown"),
            "onlyMainContent", true,    // 只取正文
            "maxAge", 3600000           // 1 小时缓存，避免重复请求
        ));

        return execute(body);
    }

    /**
     * 抓取设计参考页面，提取品牌参数（颜色、字体、Logo）。
     * Firecrawl 独家功能，对图像 Agent 非常有价值。
     */
    public FirecrawlResponse scrapeBranding(String url) throws IOException {
        String body = objectMapper.writeValueAsString(Map.of(
            "url", url,
            "formats", List.of("branding"),
            "maxAge", 86400000   // 品牌信息变化慢，缓存 24 小时
        ));

        return execute(body);
    }

    /**
     * 按自定义 Schema 提取结构化数据。
     * 例：从设计博客中提取 style_keywords 和 color_scheme。
     */
    public FirecrawlResponse scrapeWithSchema(String url, Map<String, Object> jsonSchema)
            throws IOException {
        String body = objectMapper.writeValueAsString(Map.of(
            "url", url,
            "formats", List.of(Map.of(
                "type", "json",
                "schema", jsonSchema
            )),
            "onlyMainContent", true
        ));

        return execute(body);
    }

    private FirecrawlResponse execute(String jsonBody) throws IOException {
        Request request = new Request.Builder()
            .url(apiUrl + "/v2/scrape")
            .post(RequestBody.create(jsonBody, MediaType.parse("application/json")))
            .addHeader("Content-Type", "application/json")
            .addHeader("Authorization", "Bearer " + apiKey)
            .build();

        try (Response response = httpClient.newCall(request).execute()) {
            String raw = response.body() != null ? response.body().string() : "";

            if (!response.isSuccessful()) {
                log.error("Firecrawl 错误: HTTP {} body={}", response.code(), raw);
                throw new ScrapeException("抓取失败: HTTP " + response.code());
            }

            FirecrawlResponse result = objectMapper.readValue(raw, FirecrawlResponse.class);

            if (!result.isSuccess()) {
                log.warn("Firecrawl 业务失败: {}", raw);
                throw new ScrapeException("页面抓取失败");
            }

            log.debug("Firecrawl 成功: url={} title={}",
                result.getData().getMetadata() != null
                    ? result.getData().getMetadata().get("title") : "?");
            return result;
        }
    }

    // ========== 响应模型 ==========

    @Data
    public static class FirecrawlResponse {
        @JsonProperty("success") private boolean success;
        @JsonProperty("data")    private ScrapeData data;
        @JsonProperty("error")   private String error;
    }

    @Data
    public static class ScrapeData {
        @JsonProperty("markdown")   private String markdown;
        @JsonProperty("summary")    private String summary;
        @JsonProperty("branding")   private Map<String, Object> branding;
        @JsonProperty("json")       private JsonNode extractedJson;  // schema 提取结果
        @JsonProperty("metadata")   private Map<String, Object> metadata;
        @JsonProperty("screenshot") private String screenshotUrl;
    }
}

class ScrapeException extends RuntimeException {
    public ScrapeException(String msg) { super(msg); }
}
```

### 4.4 WebFetchTool（工具层）

```java
// com.crispix.tool.search.WebFetchTool
@Slf4j
@Component
public class WebFetchTool extends BaseTool {

    private final FirecrawlClient firecrawl;
    private static final int LLM_RESULT_MAX_CHARS = 6000;  // 结果截断

    @Override
    public String getName() { return "web_fetch"; }

    @Override
    public String getDescription() {
        return """
            抓取网页内容，提取设计参考信息。

            参数:
              - url: 网页 URL（必填，仅支持 http/https）
              - mode: 抓取模式（默认 "markdown"）
                  "markdown"    → 清洁正文，适合阅读理解
                  "branding"    → 提取品牌设计参数（颜色、字体、Logo）
                  "brief"       → 仅取 AI 摘要，字数最少
              - extract_schema: JSON Schema 定义（可选，用于结构化提取）
                例: {"color_scheme": ["string"], "style_keywords": ["string"]}

            限制: 结果最多 6,000 字符，超出部分截断。
            """;
    }

    @Override
    public ToolOutput execute(Map<String, Object> params) {
        String url = (String) params.get("url");
        String mode = (String) params.getOrDefault("mode", "markdown");

        if (url == null || url.isBlank()) {
            return ToolOutput.failed("缺少 url 参数");
        }
        if (!url.startsWith("https://") && !url.startsWith("http://")) {
            return ToolOutput.failed("仅支持 HTTP/HTTPS 协议");
        }

        try {
            FirecrawlResponse result = switch (mode) {
                case "branding" -> firecrawl.scrapeBranding(url);
                case "brief"    -> firecrawl.scrapeMarkdown(url);
                default         -> firecrawl.scrapeMarkdown(url);
            };

            String content = buildContent(result, mode);
            content = truncate(content, LLM_RESULT_MAX_CHARS);

            Map<String, Object> payload = buildPayload(result, url, mode);

            return ToolOutput.builder()
                .llmResult(String.format("网页内容（%s 模式）:\n\n%s", mode, content))
                .sseEventType("web_fetch")
                .ssePayload(payload)
                .build();

        } catch (ScrapeException e) {
            return ToolOutput.failed("抓取失败: " + e.getMessage());
        } catch (Exception e) {
            log.error("WebFetch 未知异常: url={}", url, e);
            return ToolOutput.failed("页面抓取暂时不可用，请稍后重试");
        }
    }

    /** 根据模式构造给 LLM 的文本 */
    private String buildContent(FirecrawlResponse result, String mode) {
        var data = result.getData();

        return switch (mode) {
            case "branding" -> {
                var b = data.getBranding();
                if (b == null || b.isEmpty()) yield "(未提取到品牌参数)";
                StringBuilder sb = new StringBuilder("品牌设计参数:\n");
                if (b.containsKey("colors")) sb.append("  配色: ").append(b.get("colors")).append("\n");
                if (b.containsKey("fonts"))  sb.append("  字体: ").append(b.get("fonts")).append("\n");
                if (b.containsKey("logo"))   sb.append("  Logo: ").append(b.get("logo")).append("\n");
                yield sb.toString();
            }
            case "brief" -> {
                String summary = data.getSummary();
                yield summary != null ? summary : data.getMarkdown();
            }
            default -> {
                String md = data.getMarkdown();
                yield md != null ? md : "(无内容)";
            }
        };
    }

    /** 构造给前端的 SSE payload（含完整数据） */
    private Map<String, Object> buildPayload(FirecrawlResponse result, String url, String mode) {
        Map<String, Object> p = new LinkedHashMap<>();
        p.put("url", url);
        p.put("mode", mode);
        p.put("title", result.getData().getMetadata() != null
            ? result.getData().getMetadata().get("title") : "");
        if ("branding".equals(mode)) {
            p.put("branding", result.getData().getBranding());
        }
        return p;
    }

    private String truncate(String s, int max) {
        if (s == null) return "";
        return s.length() <= max ? s : s.substring(0, max) + "\n\n[... 内容已截断]";
    }
}
```

---

## 5. 与图像 Agent 场景的深度适配

### 5.1 三种典型搜索模式

Crispix 的用户在不同阶段需要不同深度的搜索，WebSearch 的 `content_mode` 正好对应：

```
Snippet 模式（规划阶段）:
  用户: "帮我做一张赛博朋克风格的电商海报"
  Agent → web_search("赛博朋克 电商海报 设计参考", content_mode="snippet")
  返回: 5 条结果的标题 + 短摘要
  Agent 用这些快速决定规划方向，< 1 秒响应

Summary 模式（深度参考阶段）:
  用户: "这个方案不够好，帮我找更详细的参考"
  Agent → web_search("赛博朋克海报 配色 构图 案例", content_mode="summary")
  返回: 5 条结果的 AI 生成摘要（每条 ~300 字）
  Agent 用这些提取具体设计参数，1-3 秒响应
```

### 5.2 WebFetch 三种场景

```
场景 A — 抓取设计文章:
  用户发来链接: "参考这个 https://www.zcool.com.cn/article/xxx"
  Agent → web_fetch(url, mode="markdown")
  → 拿到清洁正文，理解设计理念
  → 用理解到的风格描述驱动 SeedDreamTool

场景 B — 提取品牌风格（独家能力）:
  用户: "参考 Apple 官网的设计风格"
  Agent → web_fetch("https://www.apple.com.cn", mode="branding")
  → 拿到: 主色 #f5f5f7, 字体 SF Pro, Logo URL
  → 直接作为 SeedDream 的风格参数

场景 C — 结构化提取设计参数:
  用户: "从这篇设计教程里提取配色和技巧"
  Agent → web_fetch(url, mode="markdown")
  → 拿到正文后，如果你有 extract_schema 能力
  → 直接返回 {"colors": ["#0C447C","#FFFFFF"], "tips": ["留白为主","字体不超过2种"]}
```

### 5.3 System Prompt 中的搜索引导

追加到 ToolCallPrompt 的搜索专用引导：

```
### 联网搜索（web_search / web_fetch）
- 设计参考 + 技术参数: 用 web_search，content_mode="snippet"
- 深度参考 + 案例提取: 用 web_search，content_mode="summary"
- 网页链接提取: 用 web_fetch，mode="markdown"
- 品牌风格提取: 用 web_fetch，mode="branding"
- 不要凭空编造设计参数和配色——先搜索确认再生成
- web_fetch 的结果可能很长，调用后应基于摘要提取关键设计要素，
  而非把整页内容塞入下一轮 prompt
```

---

## 6. 集成到 ReAct/Plan-Solve 循环

### 6.1 工具注册

```java
// 在 AgentContext 初始化时
toolCollection.addTool(webSearchTool);
toolCollection.addTool(webFetchTool);

// 两个工具都标记为在 EXECUTION 阶段可用
// （不需要在 FORCED_PLANNING 阶段暴露，规划阶段不应联网）
```

### 6.2 典型 ReAct 交互示例

```
用户: "帮我参考 Apple 风格做一张极简海报"

think() → LLM 决策:
  1. 先搜索 Apple 设计风格参考: web_search("Apple 极简设计风格 配色 字体")
  2. 同时抓取 Apple 官网提取品牌参数: web_fetch("https://apple.com.cn", mode="branding")

act() → 并发执行两个工具:
  web_search 返回: [{title: "Apple设计哲学", snippet: "极简、留白..."}, ...]
  web_fetch 返回: {branding: {colors: [...], fonts: [...], logo: "..."}}

think() → LLM 综合信息:
  "Apple 风格 → 主色 #f5f5f7, 字体 SF Pro Display, 大量留白, 无衬线"
  → 调用 SeedDreamTool({"prompt": "...极简白底 + 大量留白 + Apple 风格...", "style_ref": "#f5f5f7"})

act() → SeedDreamTool 生成图片
```

### 6.3 结果截断与 Offloader 配合

```java
// WebSearch 和 WebFetch 的结果可能很大（尤其是 branding/full markdown）
// 已经在工具层做了截断保护：
//   - WebSearch: 单条 ≤ 400 字
//   - WebFetch: 全页 ≤ 6,000 字

// 如果后续有 Offloader，可以追加处理：
// if (offloader.shouldOffload(toolOutput)) {
//     toolOutput = offloader.offload(toolOutput, sessionId);
// }
```

---

## 7. 成本估算

### 7.1 按用户场景估算

| 场景 | 工具 | 频率/会话 | 单价 | 成本/会话 |
|------|------|----------|------|----------|
| 搜索设计参考 | web_search (snippet) | 1-2 次 | ~¥0.3 | ¥0.3-0.6 |
| 深度参考搜索 | web_search (summary) | 0-1 次 | ~¥0.8 | ¥0-0.8 |
| 抓取参考文章 | web_fetch (markdown) | 0-1 次 | ~$0.01 | $0-0.01 |
| 提取品牌参数 | web_fetch (branding) | 0-1 次 | ~$0.01 | $0-0.01 |

**假设月活 1,000 用户，每用户日均 2 次会话：**

```
月搜索量:   1,000 × 2 × 30 × 2 = 120,000 次
月搜索成本: 120,000 × ¥0.4 ≈ ¥480/月

月抓取量:   1,000 × 2 × 30 × 1 = 60,000 次
月抓取成本: 60,000 × $0.01 ≈ $600/月

合计: ¥480 + $600 ≈ ¥4,700/月
```

### 7.2 成本控制策略

```java
// 1. 每会话搜索上限（防止 LLM 搜索成瘾）
private static final int MAX_SEARCHES_PER_SESSION = 5;
private static final int MAX_FETCHES_PER_SESSION = 3;

// 2. Firecrawl 缓存利用（maxAge 参数）
//    同一 URL 在 1 小时内不重复抓取，直接走 Firecrawl 缓存

// 3. Snippet vs Summary 按需切换
//    规划阶段用 snippet（¥0.3），深度参考阶段用 summary（¥0.8）
```

---

## 8. 配置文件模板

```yaml
# application.yml

# ===== 阿里云 AI 搜索开放平台 =====
aliyun:
  search:
    host: ${ALIYUN_SEARCH_HOST}             # 在 opensearch.console.aliyun.com → API Keys 获取
    api-key: ${ALIYUN_SEARCH_API_KEY}
    workspace: ${ALIYUN_SEARCH_WORKSPACE:default}

# ===== Firecrawl =====
firecrawl:
  api-key: ${FIRECRAWL_API_KEY}             # 在 firecrawl.dev/app → API Keys 获取
  api-url: ${FIRECRAWL_API_URL:https://api.firecrawl.dev}

# ===== 搜索限制 =====
agent:
  search:
    max-per-session: 5      # 每会话最多搜索 5 次
    max-fetch-per-session: 3  # 每会话最多抓取 3 次
    default-content-mode: snippet
```

---

## 附录：获取 API Key 步骤

### 阿里云 AI 搜索

1. 登录 https://opensearch.console.aliyun.com/
2. 左侧菜单 → **API Keys**
3. 选择工作空间 `default`
4. **访问域名** → 复制公网 API 域名 → 填到 `aliyun.search.host`
5. 点击**创建 API-KEY** → 复制 → 填到 `aliyun.search.api-key`

### Firecrawl

1. 登录 https://firecrawl.dev/app
2. **API Keys** → 创建新 Key
3. 复制 `fc-xxx` → 填到 `firecrawl.api-key`
4. 免费额度：1,000 credits/月
