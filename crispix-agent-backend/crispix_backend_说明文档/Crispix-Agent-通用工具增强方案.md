# Crispix Agent 通用工具增强方案

**版本：v1.2 | 日期：2026-06-24 | 作者：AI Engineer**

---

## 目录

1. [目标与范围](#1-目标与范围)
2. [架构总览](#2-架构总览)
3. [Phase 1：Workspace 文件系统](#3-phase-1workspace-文件系统)
4. [Phase 2：WebSearch + WebFetch](#4-phase-2websearch--webfetch)
5. [Phase 3：Conversation Search](#5-phase-3conversation-search)
6. [Phase 4：Offloader 大内容卸载](#6-phase-4offloader-大内容卸载)
7. [Phase 5：PlanningAgent 确定性规划改造](#7-phase-5planningagent-确定性规划改造)
8. [Phase 6：ask_user 反问机制](#8-phase-6ask_user-反问机制)
9. [权限控制体系](#9-权限控制体系)
10. [实施路线图（按优先级排序）](#10-实施路线图按优先级排序)

---

## 1. 目标与范围

### 1.1 现状

| 已具备 | 缺失 |
|--------|------|
| 图像生成/编辑 ×3（SeedDream、NanoBanana2、GptImage2） | 文件读写（Agent 无法操作工作区文件） |
| 图像 OCR + 提示词优化 + Skill 读取 + 文件清单 + 计划管理 | 网络搜索（Agent 无法获取外部信息） |
| 跨会话 Memory（Redis L1 + MySQL L2 + CAS 乐观锁） | 历史会话检索（用户说"继续上次"无法主动搜索） |
| 上下文窗口管理（双层计量 + 两级压缩） | 大体积文件输出的上下文卸载 |
| ReAct + Plan-Solve 双模式 | 无通用 Bash/代码执行（不需要） |

### 1.2 本次增强范围

- **Workspace 文件系统**：COS 对象存储为底层的虚拟文件系统，4 个文件工具
- **WebSearch + WebFetch**：联网搜索与网页内容提取
- **Conversation Search**：跨会话历史检索
- **Offloader 机制**：大体积输出自动卸载到文件
- **权限控制**：为新工具建立 allow/deny/confirm 三级权限模型

### 1.3 不在此次范围

- Bash/代码执行（Crispix 的管线不需要）
- 容器沙箱（COST Workspace + 路径 containment 已足够）
- 多 Agent 生成工具（现有 Planner→Executor 三层已覆盖需求）
- 独立图像处理工具接入 Agent（已在路线图上，本次不展开）

---

## 2. 架构总览

```
┌──────────────────────────────────────────────────────────────────────┐
│                         Agent ReAct 循环                               │
│                                                                      │
│  think() → act()                                                     │
│    │         │                                                       │
│    │         ├─ 图像工具 (SeedDream, NanoBanana2, GptImage2)          │
│    │         ├─ 辅助工具 (ImageOcr, PromptOpt, SkillRead, Planning)   │
│    │         │                                                       │
│    │         ├─ ★ 新增: 文件工具 (FileRead, FileWrite, FileList,       │
│    │         │          FileDelete)                                  │
│    │         ├─ ★ 新增: 网络工具 (WebSearch, WebFetch)                │
│    │         └─ ★ 新增: 检索工具 (ConversationSearch)                 │
│    │                                                                 │
│    └─ PermissionGate (★ 新增: allow/deny/confirm)                    │
│                                                                      │
├──────────────────────────────────────────────────────────────────────┤
│                          基础设施层                                    │
│                                                                      │
│  ┌─────────────────┐  ┌─────────────────┐  ┌─────────────────────┐  │
│  │ Workspace 抽象层 │  │ Offloader        │  │ Memory 系统 (不变)  │  │
│  │ (★ 新增)        │  │ (★ 新增)         │  │                    │  │
│  │                 │  │                 │  │ Redis L1 + MySQL L2 │  │
│  │ CosWorkspace    │  │ 大内容自动写入   │  │ CAS 乐观锁         │  │
│  │ (COS SDK 实现)  │  │ 文件, 上下文留   │  │ 三层注入策略       │  │
│  │                 │  │ 路径引用         │  │                    │  │
│  └─────────────────┘  └─────────────────┘  └─────────────────────┘  │
└──────────────────────────────────────────────────────────────────────┘
```

**设计原则：**
- 不改动现有 Memory 系统（MySQL+Redis 对结构化数据的查询和并发优势不变）
- Workspace 层是新增的独立模块，通过接口与现有 Agent 工具系统对接
- 所有新工具遵循现有 BaseTool + ToolOutput 协议

---

## 3. Phase 1：Workspace 文件系统

### 3.1 Workspace 接口设计

对标 AgentScope 2.0 的 `WorkspaceBase`，定义 Crispix 自己的抽象：

```java
// com.crispix.workspace.Workspace
public interface Workspace {

    /**
     * 读取文件内容。返回 base64 或文件 URL。
     */
    FileContent readFile(String path, ReadMode mode);

    /**
     * 写入文件内容。
     * @return 文件的 COS URL 或预签名 URL
     */
    String writeFile(String path, byte[] content, String contentType);

    /**
     * 列出目录下的文件。
     * @param prefix   目录前缀
     * @param pattern  可选的 glob 模式（如 "*.png"），null 表示全部
     * @param maxKeys  最大返回数量，默认 50
     */
    List<FileEntry> listFiles(String prefix, String pattern, int maxKeys);

    /**
     * 删除文件。
     * @return 是否成功
     */
    boolean deleteFile(String path);

    /**
     * 检查路径是否在工作区范围内（安全校验）。
     */
    boolean isPathSafe(String path);

    /**
     * 获取工作区根路径（session-scoped）。
     */
    String getWorkspaceRoot();
}

// 文件内容封装
public record FileContent(
    String url,          // 预签名 URL（默认 60 分钟有效）
    String base64,       // base64 编码内容（ReadMode.BASE64 时）
    String contentType,
    long size
) {}

public enum ReadMode {
    URL,     // 返回预签名 URL
    BASE64   // 返回 base64（用于小文件传给 LLM）
}

// 文件条目
public record FileEntry(
    String path,         // 相对路径
    String name,         // 文件名
    long size,           // 字节数
    Instant lastModified,
    String url           // 预签名 URL
) {}
```

### 3.2 CosWorkspace 实现

```java
// com.crispix.workspace.CosWorkspace
@Component
public class CosWorkspace implements Workspace {

    private final COSClient cosClient;
    private final String bucketName;
    private final String basePrefix;  // "sessions/"

    public CosWorkspace(COSClient cosClient,
                        @Value("${cos.bucket}") String bucketName) {
        this.cosClient = cosClient;
        this.bucketName = bucketName;
        this.basePrefix = "sessions/";
    }

    public void init(String sessionId) {
        this.sessionPrefix = basePrefix + sessionId + "/workspace/";

        // 确保标准目录结构存在（COS 无目录概念，写一个 .keep 占位）
        for (String dir : List.of("inputs", "outputs", "temp")) {
            String placeholder = sessionPrefix + dir + "/.keep";
            if (!objectExists(placeholder)) {
                cosClient.putObject(bucketName, placeholder, "");
            }
        }
    }

    @Override
    public FileContent readFile(String path, ReadMode mode) {
        String fullKey = resolvePath(path);

        ObjectMetadata meta = cosClient.getObjectMetadata(bucketName, fullKey);
        long size = meta.getContentLength();
        String contentType = meta.getContentType();
        String url = cosClient.generatePresignedUrl(
            bucketName, fullKey, Date.from(Instant.now().plus(1, ChronoUnit.HOURS))
        ).toString();

        String base64 = null;
        if (mode == ReadMode.BASE64) {
            COSObject obj = cosClient.getObject(bucketName, fullKey);
            base64 = Base64.getEncoder().encodeToString(
                obj.getObjectContent().readAllBytes()
            );
        }

        return new FileContent(url, base64, contentType, size);
    }

    @Override
    public String writeFile(String path, byte[] content, String contentType) {
        String fullKey = resolvePath(path);

        ObjectMetadata meta = new ObjectMetadata();
        meta.setContentLength(content.length);
        meta.setContentType(contentType);
        cosClient.putObject(bucketName, fullKey,
            new ByteArrayInputStream(content), meta);

        return cosClient.generatePresignedUrl(
            bucketName, fullKey, Date.from(Instant.now().plus(1, ChronoUnit.HOURS))
        ).toString();
    }

    @Override
    public List<FileEntry> listFiles(String prefix, String pattern, int maxKeys) {
        String fullPrefix = resolvePath(prefix);

        ListObjectsRequest req = new ListObjectsRequest()
            .withBucketName(bucketName)
            .withPrefix(fullPrefix)
            .withDelimiter("/")
            .withMaxKeys(maxKeys);

        ObjectListing listing = cosClient.listObjects(req);

        List<FileEntry> entries = new ArrayList<>();
        for (COSObjectSummary obj : listing.getObjectSummaries()) {
            String key = obj.getKey();
            if (key.endsWith("/.keep")) continue;  // 忽略占位文件

            String relativePath = key.substring(sessionPrefix.length());
            String name = relativePath.substring(relativePath.lastIndexOf('/') + 1);

            // 客户端 glob 匹配
            if (pattern != null && !globMatch(name, pattern)) continue;

            entries.add(new FileEntry(
                relativePath, name, obj.getSize(),
                obj.getLastModified().toInstant(),
                generatePresignedUrl(key)
            ));
        }
        return entries;
    }

    @Override
    public boolean deleteFile(String path) {
        String fullKey = resolvePath(path);
        cosClient.deleteObject(bucketName, fullKey);
        return true;
    }

    @Override
    public boolean isPathSafe(String path) {
        // 归一化，防止 ../../ 逃逸
        String normalized = Paths.get(sessionPrefix, path)
            .normalize().toString()
            .replace("\\", "/");

        return normalized.startsWith(sessionPrefix);
    }

    // --- private helpers ---

    private String resolvePath(String path) {
        if (!isPathSafe(path)) {
            throw new SecurityException("路径逃逸: " + path);
        }
        return sessionPrefix + path;
    }

    private boolean globMatch(String name, String pattern) {
        // 简单实现：支持 * 通配符
        String regex = pattern
            .replace(".", "\\.")
            .replace("*", ".*")
            .replace("?", ".");
        return name.matches(regex);
    }
}
```

### 3.3 标准化目录结构

```
COS Bucket: crispix-agent-workspace/
└── sessions/
    └── {sessionId}/
        └── workspace/
            ├── .AGENTS.md           # Agent 配置声明（App 层，只读）
            ├── .MEMORY.md           # 会话内 Agent 自记笔记（Agent 可读写）
            ├── inputs/              # 用户上传的原始文件
            │   ├── .keep
            │   ├── product-shot.jpg
            │   └── reference.png
            ├── outputs/             # Agent 生成的最终产物
            │   ├── .keep
            │   ├── poster-618.png
            │   └── white-bg-result.jpg
            ├── temp/                # 中间临时文件（可被自动清理）
            │   ├── .keep
            │   └── step1-intermediate.png
            └── exports/             # 用户明确请求导出的文件（不会被清理）
                └── .keep
```

**目录权限矩阵：**

| 路径 | FileRead | FileWrite | FileDelete | FileList |
|------|----------|-----------|------------|----------|
| `.AGENTS.md` | ✅ | ❌（app 层保护） | ❌ | — |
| `.MEMORY.md` | ✅ | ✅ | ❌（防止误删） | — |
| `inputs/*` | ✅ | ❌（用户数据保护） | ❌ | ✅ |
| `outputs/*` | ✅ | ✅ | ✅（confirm 确认） | ✅ |
| `temp/*` | ✅ | ✅ | ✅ | ✅ |
| `exports/*` | ✅ | ✅ | ✅（confirm 确认） | ✅ |

### 3.4 四个文件工具实现

#### FileReadTool

```java
// com.crispix.tool.filesystem.FileReadTool
@Component
public class FileReadTool extends BaseTool {

    private final Workspace workspace;  // 注入抽象，不依赖 COS

    @Override
    public String getName() { return "file_read"; }

    @Override
    public String getDescription() {
        return """
            读取工作区中的文件内容。
            参数:
              - path: 文件在工作区内的相对路径（如 "outputs/poster.png"）
              - mode: "url" 返回可访问链接，"base64" 返回编码内容（默认 "url"）
            注意: base64 模式仅适用于小于 1MB 的文本文件。
            """;
    }

    @Override
    public ToolOutput execute(Map<String, Object> params) {
        String path = (String) params.get("path");
        String modeStr = (String) params.getOrDefault("mode", "url");
        ReadMode mode = ReadMode.valueOf(modeStr.toUpperCase());

        if (path == null || path.isBlank()) {
            return ToolOutput.failed("缺少 path 参数");
        }

        // 安全校验
        if (!workspace.isPathSafe(path)) {
            return ToolOutput.failed("路径不允许: " + path);
        }

        try {
            FileContent content = workspace.readFile(path, mode);

            Map<String, Object> payload = new HashMap<>();
            payload.put("path", path);
            payload.put("url", content.url());
            payload.put("contentType", content.contentType());
            payload.put("size", content.size());

            String llmResult;
            if (mode == ReadMode.BASE64) {
                payload.put("base64", content.base64());
                llmResult = String.format(
                    "文件 %s (%d bytes, %s) 已读取。base64 内容如下:\n%s",
                    path, content.size(), content.contentType(), content.base64()
                );
            } else {
                llmResult = String.format(
                    "文件 %s (%d bytes, %s) 的访问链接: %s",
                    path, content.size(), content.contentType(), content.url()
                );
            }

            return ToolOutput.builder()
                .llmResult(llmResult)
                .sseEventType("file_read")
                .ssePayload(payload)
                .build();

        } catch (Exception e) {
            return ToolOutput.failed("读取文件失败: " + e.getMessage());
        }
    }
}
```

#### FileWriteTool

```java
@Component
public class FileWriteTool extends BaseTool {

    private final Workspace workspace;

    @Override
    public String getName() { return "file_write"; }

    @Override
    public String getDescription() {
        return """
            将内容写入工作区的文件。
            参数:
              - path: 目标文件路径（如 "outputs/result.png"）
              - url: 要保存的文件 URL（Agent 从其他工具获得的内容 URL）
              - content_type: 内容类型（如 "image/png", "text/markdown"）
            注意: 不能写入 inputs/ 目录和 .AGENTS.md，需要权限确认。
            """;
    }

    @Override
    public ToolOutput execute(Map<String, Object> params) {
        String path = (String) params.get("path");
        String url = (String) params.get("url");
        String contentType = (String) params.getOrDefault("content_type", "application/octet-stream");

        // 目录限制检查
        if (path.startsWith("inputs/") || path.equals(".AGENTS.md")) {
            return ToolOutput.failed("不允许写入此路径: " + path);
        }

        if (!workspace.isPathSafe(path)) {
            return ToolOutput.failed("路径不允许: " + path);
        }

        try {
            // 下载 URL 内容
            byte[] content = downloadFromUrl(url);
            String resultUrl = workspace.writeFile(path, content, contentType);

            Map<String, Object> payload = new HashMap<>();
            payload.put("path", path);
            payload.put("url", resultUrl);
            payload.put("size", content.length);

            return ToolOutput.builder()
                .llmResult(String.format("文件已写入: %s (%d bytes)", path, content.length))
                .sseEventType("file_write")
                .ssePayload(payload)
                .build();

        } catch (Exception e) {
            return ToolOutput.failed("写入文件失败: " + e.getMessage());
        }
    }

    private byte[] downloadFromUrl(String url) throws IOException {
        // 使用 HTTP 客户端下载文件内容
        // 注意：需要限制最大下载大小（如 100MB）
        // 需要限制允许的 URL 协议（仅 https://）
    }
}
```

#### FileListTool

```java
@Component
public class FileListTool extends BaseTool {

    private final Workspace workspace;

    @Override
    public String getName() { return "file_list"; }

    @Override
    public String getDescription() {
        return """
            列出工作区目录下的文件。
            参数:
              - prefix: 目录前缀（如 "outputs/", "inputs/"，默认 "" 列出全部）
              - pattern: glob 过滤模式（如 "*.png", "result*"，默认 null 返回全部）
              - max_keys: 最大返回数量（默认 20）
            """;
    }

    @Override
    public ToolOutput execute(Map<String, Object> params) {
        String prefix = (String) params.getOrDefault("prefix", "");
        String pattern = (String) params.getOrDefault("pattern", null);
        int maxKeys = ((Number) params.getOrDefault("max_keys", 20)).intValue();

        if (!workspace.isPathSafe(prefix)) {
            return ToolOutput.failed("路径不允许: " + prefix);
        }

        try {
            List<FileEntry> files = workspace.listFiles(prefix, pattern, maxKeys);

            StringBuilder sb = new StringBuilder();
            sb.append(String.format("工作区 %s 下的文件 (%d 个):\n", prefix, files.size()));
            for (FileEntry f : files) {
                sb.append(String.format("  - %s (%s, %d bytes)\n",
                    f.name(), humanReadableSize(f.size()), f.size()));
            }

            Map<String, Object> payload = new HashMap<>();
            payload.put("prefix", prefix);
            payload.put("files", files);

            return ToolOutput.builder()
                .llmResult(sb.toString())
                .sseEventType("file_list")
                .ssePayload(payload)
                .build();

        } catch (Exception e) {
            return ToolOutput.failed("列出文件失败: " + e.getMessage());
        }
    }

    private String humanReadableSize(long bytes) {
        if (bytes < 1024) return bytes + "B";
        if (bytes < 1024 * 1024) return String.format("%.1fKB", bytes / 1024.0);
        return String.format("%.1fMB", bytes / (1024.0 * 1024));
    }
}
```

#### FileDeleteTool

```java
@Component
public class FileDeleteTool extends BaseTool {

    private final Workspace workspace;

    @Override
    public String getName() { return "file_delete"; }

    @Override
    public String getDescription() {
        return """
            删除工作区中的文件。
            参数:
              - path: 要删除的文件路径
            限制: 不能删除 inputs/ 目录下的文件，不能删除 .AGENTS.md 和 .MEMORY.md。
            删除 outputs/ 和 exports/ 下的文件需要用户确认。
            """;
    }

    @Override
    public ToolOutput execute(Map<String, Object> params) {
        String path = (String) params.get("path");

        if (path == null || path.isBlank()) {
            return ToolOutput.failed("缺少 path 参数");
        }

        // 保护关键目录
        if (path.startsWith("inputs/") ||
            path.equals(".AGENTS.md") ||
            path.equals(".MEMORY.md")) {
            return ToolOutput.failed("不允许删除此路径（受保护）: " + path);
        }

        if (!workspace.isPathSafe(path)) {
            return ToolOutput.failed("路径不允许: " + path);
        }

        try {
            workspace.deleteFile(path);
            return ToolOutput.success("文件已删除: " + path);
        } catch (Exception e) {
            return ToolOutput.failed("删除文件失败: " + e.getMessage());
        }
    }
}
```

### 3.5 Workspace 会话初始化与销毁

```java
// 在 GenieController / AgentContext 初始化时
workspace.init(sessionId);

// 在 SSE 连接 onCompletion / onTimeout / onError 时
// 仅清理 temp/ 目录
workspace.cleanupTemp();  // 异步执行，不阻塞
```

---

## 4. Phase 2：WebSearch + WebFetch

### 4.1 WebSearchTool

```java
@Component
public class WebSearchTool extends BaseTool {

    private final SearchApiClient searchClient;  // 如 Bing API, SerpAPI, 阿里云搜索

    @Override
    public String getName() { return "web_search"; }

    @Override
    public String getDescription() {
        return """
            在互联网上搜索信息。
            参数:
              - query: 搜索关键词
              - max_results: 最大返回数量（默认 5，最大 10）
              - topic: 搜索领域（general/news/programming/design，默认 general）
            返回: 搜索结果列表（标题、URL、摘要）。
            """;
    }

    @Override
    public ToolOutput execute(Map<String, Object> params) {
        String query = (String) params.get("query");
        int maxResults = Math.min(
            ((Number) params.getOrDefault("max_results", 5)).intValue(), 10
        );
        String topic = (String) params.getOrDefault("topic", "general");

        if (query == null || query.isBlank()) {
            return ToolOutput.failed("缺少 query 参数");
        }

        try {
            List<SearchResult> results = searchClient.search(query, maxResults, topic);

            StringBuilder sb = new StringBuilder();
            sb.append(String.format("搜索 "%s" 的结果 (%d 条):\n\n", query, results.size()));
            for (int i = 0; i < results.size(); i++) {
                SearchResult r = results.get(i);
                sb.append(String.format("%d. %s\n   URL: %s\n   %s\n\n",
                    i + 1, r.title(), r.url(), r.snippet()));
            }

            Map<String, Object> payload = new HashMap<>();
            payload.put("query", query);
            payload.put("results", results);

            return ToolOutput.builder()
                .llmResult(sb.toString())
                .sseEventType("web_search")
                .ssePayload(payload)
                .build();

        } catch (Exception e) {
            return ToolOutput.failed("搜索失败: " + e.getMessage());
        }
    }
}
```

### 4.2 WebFetchTool

```java
@Component
public class WebFetchTool extends BaseTool {

    private final WebFetchService fetchService;  // HTML→Markdown 转换

    @Override
    public String getName() { return "web_fetch"; }

    @Override
    public String getDescription() {
        return """
            抓取网页内容并提取关键信息。
            参数:
              - url: 要抓取的网页 URL
              - extract_prompt: 提取信息的提示词（可选，如 "提取所有设计参考图的描述"）
            注意: 仅支持 HTTP/HTTPS 协议，结果最多返回 8000 字符。
            """;
    }

    @Override
    public ToolOutput execute(Map<String, Object> params) {
        String url = (String) params.get("url");
        String extractPrompt = (String) params.get("extract_prompt");

        if (url == null || url.isBlank()) {
            return ToolOutput.failed("缺少 url 参数");
        }

        // 协议校验
        if (!url.startsWith("https://") && !url.startsWith("http://")) {
            return ToolOutput.failed("仅支持 HTTP/HTTPS 协议");
        }

        try {
            // 抓取 + HTML 转 Markdown
            String markdown = fetchService.fetchAsMarkdown(url);

            // 如果指定了提取提示词，用轻量模型做信息提取
            String result = markdown;
            if (extractPrompt != null && !extractPrompt.isBlank()) {
                result = fetchService.extractWithPrompt(markdown, extractPrompt);
            }

            // 截断（保护上下文窗口）
            if (result.length() > 8000) {
                result = result.substring(0, 8000) + "\n\n[... 内容已截断]";
            }

            Map<String, Object> payload = new HashMap<>();
            payload.put("url", url);
            payload.put("content", result);

            return ToolOutput.builder()
                .llmResult(String.format("网页 %s 的内容:\n\n%s", url, result))
                .sseEventType("web_fetch")
                .ssePayload(payload)
                .build();

        } catch (Exception e) {
            return ToolOutput.failed("抓取失败: " + e.getMessage());
        }
    }
}
```

### 4.3 搜索 API 选型建议

| 方案 | 成本 | 优点 | 缺点 |
|------|------|------|------|
| Bing Search API v7 | $3/1000 次 | 中文结果好，稳定 | 需 Azure 账号 |
| SerpAPI | $50/月 | 支持 Google/Bing 等多引擎 | 成本偏高 |
| 阿里云智能搜索 | 按量付费 | 与现有阿里云生态一致 | 结果可能不如 Google |
| 自建 SearXNG | 免费（自运维） | 隐私好，无调用限制 | 需维护服务 |

**推荐**：优先用阿里云智能搜索（你已有阿里云账号，生态一致，接入最快）。

---

## 5. Phase 3：Conversation Search

### 5.1 设计思路

你已经有 ConversationContextMemoryService 存了跨会话记忆，但这个数据 Agent 不能主动检索——只能由系统被动注入。Conversation Search 工具让 Agent 能说"帮我找上次关于电商海报的对话"。

**不新建存储，直接查 MySQL**。你的 `recentTurns` 已经在 MySQL 里了，加一个全文索引即可。

### 5.2 ConversationSearchTool

```java
@Component
public class ConversationSearchTool extends BaseTool {

    private final ConversationSearchService searchService;

    @Override
    public String getName() { return "conversation_search"; }

    @Override
    public String getDescription() {
        return """
            在历史会话中搜索相关内容。
            参数:
              - query: 搜索关键词或问题
              - max_results: 最大返回数量（默认 3）
              - project_id: 限定项目范围（可选，默认当前项目）
              - days_back: 搜索最近 N 天的会话（默认 30）
            返回: 匹配的会话片段（含时间、摘要和相关轮次）。
            """;
    }

    @Override
    public ToolOutput execute(Map<String, Object> params) {
        String query = (String) params.get("query");
        int maxResults = ((Number) params.getOrDefault("max_results", 3)).intValue();
        Long projectId = (Long) params.get("project_id");
        int daysBack = ((Number) params.getOrDefault("days_back", 30)).intValue();

        if (query == null || query.isBlank()) {
            return ToolOutput.failed("缺少 query 参数");
        }

        try {
            List<ConversationSnippet> results =
                searchService.search(query, maxResults, projectId, daysBack);

            if (results.isEmpty()) {
                return ToolOutput.success("未在历史会话中找到相关内容。");
            }

            StringBuilder sb = new StringBuilder();
            sb.append(String.format("搜索 "%s" 在历史会话中找到 %d 条结果:\n\n", query, results.size()));

            for (int i = 0; i < results.size(); i++) {
                ConversationSnippet r = results.get(i);
                sb.append(String.format("## %d. %s\n", i + 1, r.title()));
                sb.append(String.format("   时间: %s\n", r.createdAt()));
                sb.append(String.format("   摘要: %s\n", r.summary()));
                sb.append(String.format("   关键产出: %s\n", r.artifacts()));
                sb.append(String.format("   会话ID: %s\n\n", r.sessionId()));
            }

            Map<String, Object> payload = new HashMap<>();
            payload.put("query", query);
            payload.put("results", results);

            return ToolOutput.builder()
                .llmResult(sb.toString())
                .sseEventType("conversation_search")
                .ssePayload(payload)
                .build();

        } catch (Exception e) {
            return ToolOutput.failed("搜索历史会话失败: " + e.getMessage());
        }
    }
}
```

### 5.3 ConversationSearchService 实现

```java
@Service
public class ConversationSearchService {

    private final JdbcTemplate jdbc;

    /**
     * 基于 MySQL 全文索引或 LIKE 查询历史会话。
     *
     * 方案 A（推荐，性能好）：
     *   ALTER TABLE conversation_memory
     *   ADD FULLTEXT INDEX ft_summary_turns (summary, recent_turns);
     *
     *   查询: SELECT ... WHERE MATCH(summary, recent_turns) AGAINST(? IN BOOLEAN MODE)
     *
     * 方案 B（简单，数据量小时直接 LIKE）：
     *   查询: SELECT ... WHERE summary LIKE ? OR recent_turns LIKE ?
     */
    public List<ConversationSnippet> search(
            String query, int maxResults, Long projectId, int daysBack) {

        // 方案 A：全文索引
        String sql = """
            SELECT session_id, summary, recent_turns, artifacts, created_at
            FROM conversation_memory
            WHERE MATCH(summary, recent_turns) AGAINST(? IN BOOLEAN MODE)
              AND (? IS NULL OR project_id = ?)
              AND created_at >= DATE_SUB(NOW(), INTERVAL ? DAY)
            ORDER BY created_at DESC
            LIMIT ?
            """;

        return jdbc.query(sql,
            ps -> {
                ps.setString(1, query);
                ps.setObject(2, projectId);
                ps.setObject(3, projectId);
                ps.setInt(4, daysBack);
                ps.setInt(5, maxResults);
            },
            (rs, rowNum) -> new ConversationSnippet(
                rs.getString("session_id"),
                extractTitle(rs.getString("summary")),
                truncate(rs.getString("summary"), 200),
                rs.getString("artifacts"),
                rs.getTimestamp("created_at").toInstant()
            )
        );
    }
}
```

**MySQL DDL（需执行一次）：**

```sql
-- 如果 summary 和 recent_turns 是 JSON/TEXT 类型
ALTER TABLE conversation_memory
ADD FULLTEXT INDEX ft_memory_search (summary, recent_turns);
```

---

## 6. Phase 4：Offloader 大内容卸载

### 6.1 问题

当 ListSessionFiles 返回 50 个文件、WebFetch 返回 8000 字符、FileRead base64 模式返回 2MB 图片时，这些内容直接塞回 LLM 上下文会：
1. 撑爆 token 预算
2. 使 LLM 注意力分散
3. 后续压缩策略被频繁触发，丢失有用信息

### 6.2 Offloader 设计

```java
@Component
public class ToolOutputOffloader {

    private final Workspace workspace;

    private static final int LLM_RESULT_MAX_CHARS = 3000;    // llmResult 最大字符数
    private static final int OFFLOAD_THRESHOLD_BYTES = 1024 * 100;  // 100KB 触发卸载

    /**
     * 判断工具输出是否需要卸载。
     * 触发条件：
     *   1. llmResult 超过 3000 字符
     *   2. 或输出包含 >100KB 的二进制内容
     */
    public boolean shouldOffload(ToolOutput output) {
        if (output.getLlmResult() != null &&
            output.getLlmResult().length() > LLM_RESULT_MAX_CHARS) {
            return true;
        }
        if (output.getSsePayload() != null) {
            Object size = output.getSsePayload().get("size");
            if (size instanceof Number && ((Number) size).longValue() > OFFLOAD_THRESHOLD_BYTES) {
                return true;
            }
        }
        return false;
    }

    /**
     * 将超大输出卸载到文件，返回精简版。
     */
    public ToolOutput offload(ToolOutput output, String sessionId) {
        String toolName = output.getSseEventType();
        String fileName = String.format("temp/offload_%s_%s.txt",
            toolName, UUID.randomUUID().toString().substring(0, 8));

        // 写入文件
        byte[] content = output.getLlmResult().getBytes(StandardCharsets.UTF_8);
        String fileUrl = workspace.writeFile(fileName, content, "text/plain");

        // 生成精简版 llmResult
        String summary;
        if (output.getLlmResult().length() <= 300) {
            summary = output.getLlmResult();
        } else {
            summary = output.getLlmResult().substring(0, 300) + "...";
        }

        String compactResult = String.format(
            "%s\n\n[完整输出 (%d 字符) 已保存至: %s | 可用 file_read 读取]",
            summary, output.getLlmResult().length(), fileName
        );

        return ToolOutput.builder()
            .llmResult(compactResult)
            .sseEventType(output.getSseEventType())
            .ssePayload(output.getSsePayload())
            .failed(output.isFailed())
            .failReason(output.getFailReason())
            .build();
    }
}
```

### 6.3 集成到 act() 流程

```java
// 在 ReactImplAgent.act() 方法中，工具执行完成后
ToolOutput rawOutput = executeTool(toolCall);

// ★ 新增：卸载检查
if (offloader.shouldOffload(rawOutput)) {
    rawOutput = offloader.offload(rawOutput, sessionId);
}

// 将处理后的输出写入 LLM 记忆
memory.add(toolMessage(rawOutput));
```

---

## 7. Phase 5：PlanningAgent 确定性规划改造

### 7.1 问题根因

当前 Plan-Solve 模式中，PlanningAgent 调用 LLM 时 PlanningTool 只是众多可用工具之一，模型有概率绕过规划直接调用执行工具，导致无计划产出。

**根因不是 prompt 不够强，而是架构上给了 LLM 绕过去的权限。**

### 7.2 解决方案：三阶段强制分离 + 工具可见性控制

```
改造后的流程:

┌─────────────────────────────────────────────────────────┐
│  Phase 1: FORCED_PLANNING（强制规划）                     │
│  可用工具: 仅 PlanningTool.create                        │
│  提示词: "你的唯一任务是创建执行计划"                     │
│  输出验证: plan.steps.size() >= 1                        │
│  失败策略: 重试 2 次 → 降级为单步兜底计划                 │
├─────────────────────────────────────────────────────────┤
│  Phase 2: PLAN_REFINEMENT（可选优化）                     │
│  可用工具: PlanningTool.update + 只读查询工具             │
│  目的: LLM 审视计划后微调                                │
├─────────────────────────────────────────────────────────┤
│  Phase 3: EXECUTION（逐步执行）                           │
│  可用工具: 全部执行工具                                  │
│  PlanningTool 限: 仅 mark_step / finish                  │
│  每个 ExecutorAgent 严格按 plan.steps 执行                │
└─────────────────────────────────────────────────────────┘
```

**核心原则：模型想跳过规划？它连执行工具的影子都看不见。**

### 7.3 AgentPhase 枚举 + 工具可见性控制

```java
// com.crispix.agent.AgentPhase
public enum AgentPhase {
    /**
     * 强制规划阶段——只有 PlanningTool 可见。
     * LLM 除了创建计划没有其他选择。
     */
    FORCED_PLANNING,

    /**
     * 计划优化阶段——PlanningTool.update + 只读查询工具。
     * 允许 LLM 审视并微调计划。
     */
    PLAN_REFINEMENT,

    /**
     * 执行阶段——全部执行工具可见。
     * PlanningTool 仅保留 mark_step & finish 命令。
     */
    EXECUTION
}


// com.crispix.tool.ToolCollection
public class ToolCollection {

    private final Map<String, BaseTool> allTools = new LinkedHashMap<>();

    /**
     * 返回指定 Phase 可用的工具子集。
     */
    public ToolCollection forPhase(AgentPhase phase) {
        ToolCollection subset = new ToolCollection();
        for (BaseTool tool : allTools.values()) {
            if (tool.isAvailableInPhase(phase)) {
                subset.addTool(tool);
            }
        }
        return subset;
    }
}


// com.crispix.tool.BaseTool（新增方法）
public abstract class BaseTool {

    // 现有方法保持不变...

    /**
     * 声明本工具在哪些 AgentPhase 中可用。
     * 默认: 仅 EXECUTION。
     * PlanningTool 需覆盖为 FORCED_PLANNING + EXECUTION。
     */
    public Set<AgentPhase> getAvailablePhases() {
        return Set.of(AgentPhase.EXECUTION);
    }
}


// com.crispix.tool.PlanningTool（覆盖）
public class PlanningTool extends BaseTool {

    @Override
    public Set<AgentPhase> getAvailablePhases() {
        return Set.of(AgentPhase.FORCED_PLANNING, AgentPhase.PLAN_REFINEMENT, AgentPhase.EXECUTION);
    }

    // create / update / mark_step / finish 四个命令
    // 在不同 Phase 下暴露不同的命令子集
    public Set<String> getAvailableCommands(AgentPhase phase) {
        return switch (phase) {
            case FORCED_PLANNING  -> Set.of("create");
            case PLAN_REFINEMENT  -> Set.of("create", "update");
            case EXECUTION        -> Set.of("mark_step", "finish");
        };
    }
}
```

### 7.4 PlanningAgent 三阶段实现

```java
// com.crispix.agent.PlanningAgent（改造后）
@Slf4j
public class PlanningAgent extends BaseAgent {

    private static final int MAX_PLAN_RETRIES = 2;

    @Override
    public AgentResult run(String query, AgentContext context) {

        // ===== Phase 1: 强制规划 =====
        PlanResult plan = forcedPlanning(query, context);

        // 推送 plan SSE 事件（前端展示计划步骤）
        printer.sendPlan(plan);

        // ===== Phase 2: 可选优化 =====
        if (plan.getSteps().size() > 1) {
            plan = refinePlan(plan, query, context);
        }

        // ===== Phase 3: 交给 Executor =====
        return executePlanWithExecutors(plan, context);
    }

    /**
     * Phase 1: 强制规划。
     * 只暴露 planning.create，LLM 没有其他工具可调用。
     */
    private PlanResult forcedPlanning(String query, AgentContext context) {

        for (int attempt = 0; attempt <= MAX_PLAN_RETRIES; attempt++) {

            // ★ 关键: 构建仅含 PlanningTool.create 的工具定义
            ToolCollection planningOnlyTools = toolCollection
                .forPhase(AgentPhase.FORCED_PLANNING);

            // ★ 关键: 专用规划提示词
            String prompt = buildPlanningPrompt(query, attempt);
            context.getMemory().add(systemMessage(prompt));

            // 调用 LLM (非流式)
            LlmResult result = llmClient.chat(
                context.getMemory(),
                planningOnlyTools.toToolDefinitions()
            );

            // 提取计划
            PlanResult plan = extractPlanFromToolCalls(result);

            // ★ 验证: 计划必须非空且至少一步
            if (plan != null && !plan.getSteps().isEmpty()) {
                log.info("规划成功: attempt={} steps={}", attempt, plan.getSteps().size());
                metrics.recordPlanSuccess(attempt);
                return plan;
            }

            log.warn("规划失败: attempt={} reason={}",
                attempt, plan == null ? "无工具调用" : "空计划");

            // 重试前注入失败反馈
            context.getMemory().add(userMessage(
                "你上一次没有创建有效的执行计划。请调用 planning.create " +
                "创建至少一个步骤。不要再做其他任何事情。"
            ));

            metrics.recordPlanRetry(attempt);
        }

        // 所有重试失败 → 降级兜底
        log.error("强制规划全部失败，降级为单步默认计划");
        metrics.recordPlanFallback();
        return createFallbackPlan(query);
    }

    /**
     * 构造"强制规划"提示词——不给 LLM 任何回旋余地。
     */
    private String buildPlanningPrompt(String query, int retryAttempt) {
        StringBuilder sb = new StringBuilder();

        sb.append("""
            你是一个任务规划器。你的**唯一职责**是将用户需求拆解为可执行的步骤。

            ## 规则（必须严格遵守）
            1. 你必须调用 planning.create 创建计划——这是你唯一可用的工具
            2. 不要尝试直接执行任务——你没有执行工具
            3. 不要问用户问题——直接根据需求制定计划
            4. 每个步骤必须明确、可独立执行、有清晰产出
            5. 步骤数控制在 1-5 个

            ## 步骤格式要求
            每个步骤需要:
              - title: 简短标题 (≤15字)
              - description: 该步骤的具体操作和预期产出
            """);

        if (retryAttempt > 0) {
            sb.append(String.format("""

                ## !! 重要提醒（第 %d 次重试）
                你上一次的回复**没有创建有效计划**。
                这次你必须调用 planning.create，否则任务将彻底失败。
                除了调用 planning.create 之外，什么都不要做。
                """, retryAttempt));
        }

        sb.append("\n## 用户需求\n");
        sb.append(query);
        sb.append("\n\n现在，立即调用 planning.create 创建计划。");

        return sb.toString();
    }

    /**
     * 从 LLM 的 toolCalls 中提取 PlanningTool.create 的参数生成 PlanResult。
     */
    private PlanResult extractPlanFromToolCalls(LlmResult result) {
        if (result.getToolCalls() == null || result.getToolCalls().isEmpty()) {
            return null;  // LLM 完全没调工具
        }

        for (ToolCall call : result.getToolCalls()) {
            if (!"planning".equals(call.getName())) continue;

            Map<String, Object> args = call.getParams();
            String command = (String) args.get("command");
            if (!"create".equals(command)) continue;

            @SuppressWarnings("unchecked")
            List<Map<String, Object>> steps =
                (List<Map<String, Object>>) args.get("steps");

            if (steps == null || steps.isEmpty()) {
                return PlanResult.empty();  // 调了 create 但步骤为空
            }

            PlanResult plan = new PlanResult();
            for (int i = 0; i < steps.size(); i++) {
                Map<String, Object> step = steps.get(i);
                plan.addStep(new PlanStep(
                    i + 1,
                    (String) step.getOrDefault("title", "步骤 " + (i + 1)),
                    (String) step.getOrDefault("description", ""),
                    i == 0 ? PlanStepStatus.IN_PROGRESS : PlanStepStatus.NOT_STARTED
                ));
            }
            return plan;
        }

        return null;  // 调了工具但不是 planning.create
    }

    /**
     * Phase 2: 计划优化（可选）。
     * 允许 LLM 审视已创建的计划并微调。
     */
    private PlanResult refinePlan(PlanResult plan, String query, AgentContext context) {
        ToolCollection refinementTools = toolCollection
            .forPhase(AgentPhase.PLAN_REFINEMENT);

        String prompt = String.format("""
            你已创建以下执行计划，请审视并决定是否需要调整:

            %s

            用户原始需求: %s

            如果计划合理，回复 "计划确认，无需调整"。
            如果需要调整，调用 planning.update 修改。
            """, plan.toMarkdown(), query);

        context.getMemory().add(systemMessage(prompt));

        LlmResult result = llmClient.chat(
            context.getMemory(),
            refinementTools.toToolDefinitions()
        );

        // 如果 LLM 调了 planning.update，提取更新后的计划
        PlanResult updated = extractPlanFromToolCalls(result);
        return updated != null ? updated : plan;
    }

    /**
     * 降级兜底：生成一个"直接执行"的单步计划。
     */
    private PlanResult createFallbackPlan(String query) {
        PlanResult fallback = new PlanResult();
        fallback.addStep(new PlanStep(
            1,
            "执行用户需求",
            "用户原始需求: " + truncate(query, 200),
            PlanStepStatus.IN_PROGRESS
        ));
        return fallback;
    }
}
```

### 7.5 改造前后对比

| 场景 | 改造前 | 改造后 |
|------|--------|--------|
| LLM 跳过规划 | Agent 直接干活，用户不知道发生了什么 | LLM 看不到执行工具，**物理上无法跳过** |
| 规划为空 | Agent 卡住或乱跑 | 重试 2 次 → 降级为单步兜底计划 |
| 规划质量差 | 靠 prompt 祈祷 | Phase 2 允许审视微调，但强制保底 |
| 用户感知 | "有时候有规划有时候没有，不稳定" | **每次 Plan-Solve 都出计划** |
| 开发者调试 | 不知道为什么没规划 | 日志清晰: attempt 0/1/2 → fallback，metrics 可追踪 |

### 7.6 新增 metrics

```java
// 用于追踪规划可靠性
plan.success.count          // 规划成功（含重试后成功）
plan.success.latency_ms     // 规划耗时分布
plan.retry.count            // 需要重试的次数分布
plan.fallback.count         // 降级兜底次数（告警指标）
plan.steps.avg              // 平均计划步骤数
```

---

## 8. Phase 6：ask_user 反问机制

### 8.1 问题

当前 Agent 在需求不明确时只能"硬猜"，导致产出不符合用户预期。需要在 ReAct 循环中嵌入双向交互能力——Agent 主动向用户提问，用户补充信息后继续执行。

### 8.2 设计思路

**把 `ask_user` 做成一个工具**，LLM 像调用 SeedDreamTool 一样调用它。区别在于：`ask_user` 会让 Agent 进入 `WAITING_FOR_USER` 状态，通过 SSE 推送问题到前端，阻塞等待用户响应，然后将响应作为工具结果注入 Memory 继续执行。

**与现有 PermissionGate confirm 的前端链路完全复用**——同一个问题渲染组件，同一套响应端点。

### 8.3 Agent 状态机扩展

```java
// BaseAgent — 在现有 IDLE/RUNNING/FINISHED/ERROR 上加一个新状态
public enum AgentState {
    IDLE,
    RUNNING,
    WAITING_FOR_USER,   // ★ 新增: 等待用户补充信息
    FINISHED,
    ERROR
}
```

### 8.4 AskUserTool 实现

```java
// com.crispix.tool.interaction.AskUserTool
@Component
public class AskUserTool extends BaseTool {

    private final UserResponseRegistry responseRegistry;

    @Override
    public String getName() { return "ask_user"; }

    @Override
    public String getDescription() {
        return """
            当需要用户澄清需求、选择方案或补充信息时调用。

            参数:
              - question: 向用户提出的问题文本（必填）
              - type: 问题类型 —— "select" / "multi_select" / "text" / "file"（默认 "text"）
              - options: 选项列表（type 为 select/multi_select 时必填）
                        每项: {"label": "科技蓝", "value": "#0C447C", "description": "深蓝配色"}
              - default_value: 默认值/兜底值（用户 60 秒不回复时使用，必填）
              - allow_skip: 是否允许用户跳过（默认 true）

            使用原则:
              1. 每轮对话最多反问 1 次，避免连续追问
              2. 必须有明确的 default_value 以备用户不回复
              3. 选项不超过 5 个，超出用 text 类型
              4. 仅在真正需要决策时使用——已有足够信息的不要反问
            """;
    }

    @Override
    public ToolOutput execute(Map<String, Object> params) {
        String question   = (String) params.get("question");
        String type       = (String) params.getOrDefault("type", "text");
        List<Map<String, Object>> options = (List) params.get("options");
        String defaultVal = (String) params.get("default_value");
        boolean allowSkip = (boolean) params.getOrDefault("allow_skip", true);

        // 参数校验
        if (question == null || question.isBlank()) {
            return ToolOutput.failed("缺少 question 参数");
        }
        if (("select".equals(type) || "multi_select".equals(type)) &&
            (options == null || options.isEmpty())) {
            return ToolOutput.failed(type + " 类型需要提供 options");
        }
        if (defaultVal == null || defaultVal.isBlank()) {
            return ToolOutput.failed("必须提供 default_value（用户不回复时的兜底值）");
        }

        String questionId = UUID.randomUUID().toString().substring(0, 8);

        // 构建 SSE payload
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("questionId", questionId);
        payload.put("question", question);
        payload.put("type", type);
        payload.put("options", options);
        payload.put("defaultValue", defaultVal);
        payload.put("allowSkip", allowSkip);
        payload.put("timeout", 60);

        // 注册等待
        CompletableFuture<String> responseFuture = new CompletableFuture<>();
        responseRegistry.register(questionId, responseFuture);

        try {
            String userResponse = responseFuture.get(60, TimeUnit.SECONDS);

            Map<String, Object> resultPayload = new LinkedHashMap<>();
            resultPayload.put("questionId", questionId);
            resultPayload.put("response", userResponse);

            return ToolOutput.builder()
                .llmResult(String.format(
                    "用户对 \"%s\" 的回复: %s", question, userResponse))
                .sseEventType("ask_user_response")
                .ssePayload(resultPayload)
                .build();

        } catch (TimeoutException e) {
            responseRegistry.remove(questionId);

            return ToolOutput.builder()
                .llmResult(String.format(
                    "用户对 \"%s\" 未在 60 秒内回复。使用默认值: %s", question, defaultVal))
                .sseEventType("ask_user_timeout")
                .ssePayload(Map.of("questionId", questionId, "default_used", defaultVal))
                .build();

        } catch (Exception e) {
            responseRegistry.remove(questionId);
            return ToolOutput.failed("反问交互异常: " + e.getMessage());
        }
    }

    @Override
    public ToolType getToolType() { return ToolType.INTERACTION; }
    @Override
    public String getDisplayName() { return "需要补充信息"; }
}


// com.crispix.agent.interaction.UserResponseRegistry
@Component
public class UserResponseRegistry {

    private final ConcurrentHashMap<String, CompletableFuture<String>> waitingQuestions
        = new ConcurrentHashMap<>();

    public void register(String questionId, CompletableFuture<String> future) {
        waitingQuestions.put(questionId, future);
    }

    public boolean respond(String questionId, String response) {
        CompletableFuture<String> future = waitingQuestions.remove(questionId);
        if (future != null) {
            return future.complete(response);  // 唤醒阻塞的 ask_user
        }
        return false;
    }

    public void remove(String questionId) {
        waitingQuestions.remove(questionId);
    }
}
```

### 8.5 用户响应端点

```java
// AgentController 新增端点
@PostMapping("/api/agent/{sessionId}/respond")
public ResponseEntity<Map<String, Object>> respondToQuestion(
        @PathVariable String sessionId,
        @RequestBody Map<String, String> body) {

    String questionId = body.get("questionId");
    String response   = body.get("response");

    boolean accepted = responseRegistry.respond(questionId, response);

    return accepted
        ? ResponseEntity.ok(Map.of("status", "accepted"))
        : ResponseEntity.status(404).body(Map.of(
            "error", "questionId 不存在或已超时"
          ));
}
```

### 8.6 SSE 事件格式（四种问题类型）

```json
// select — 单选
{
  "event": "ask_user",
  "data": { "questionId": "a3f8", "question": "选择海报风格", "type":"select",
    "options": [{"label":"科技蓝","value":"tech","description":"深蓝+霓虹"},
                {"label":"极简白","value":"minimal","description":"白底+细字体"}],
    "defaultValue": "tech", "allowSkip": true, "timeout": 60 }
}

// text — 自由输入
{ "event":"ask_user", "data":{"questionId":"b4g9", "question":"请描述想要的主色调",
    "type":"text", "defaultValue":"蓝色", "allowSkip":true, "timeout":60 } }

// file — 请求上传
{ "event":"ask_user", "data":{"questionId":"c5h0", "question":"请上传参考图",
    "type":"file", "defaultValue":"skip", "allowSkip":true, "timeout":60 } }
```

### 8.7 集成到 act() 流程

```java
// ReactImplAgent.act() 中
if ("ask_user".equals(call.getName())) {

    // 反问次数检查
    if (context.getAskUserCount() >= MAX_ASKS_PER_SESSION) {
        memory.add(toolMessage(ToolOutput.failed(
            "已达到反问上限，请基于现有信息继续。")));
        return;
    }
    context.incrementAskUserCount();

    this.state = AgentState.WAITING_FOR_USER;
    printer.sendAskUser(call.getParams());   // SSE 推送问题

    ToolOutput output = executeTool(call);   // 内部阻塞等待响应
    this.state = AgentState.RUNNING;

    memory.add(toolMessage(output));
    return;
}
```

### 8.8 三重保护机制

```java
// 1. 每会话反问上限
private static final int MAX_ASKS_PER_SESSION = 3;

// 2. 超时兜底（工具内部 60 秒 timeou
//    必须填 default_value，在 system prompt 中强制约束）

// 3. System prompt 约束（追加到 ToolCallPrompt）
/*
### 反问规则
- 每轮对话最多反问 1 次
- 如果上一轮已经问过且用户回复了，不能就同一主题再问
- 有明确默认值时优先使用默认值，减少反问
- 反问时必须提供 default_value，以备用户不回复
*/
```

### 8.9 与 PermissionGate confirm 的前端复用

```
前端统一交互渲染器:

 switch (event.type) {
   case "confirm_request":    // 来自 PermissionGate
     → 确认弹窗 (是/否)
     → 响应: POST /api/agent/{sid}/confirm

   case "ask_user":           // 来自 AskUserTool
     → 根据 question.type:
       select       → 下拉选择器
       multi_select → 复选框组
       text         → 输入框
       file         → 上传按钮
     → 响应: POST /api/agent/{sid}/respond
 }
```

---

## 9. 权限控制体系

### 9.1 PermissionGate 设计

参照 AgentScope 2.0 的三级模型，在工具调度层加一道闸门：

```java
public enum PermissionDecision {
    ALLOW,   // 直接放行
    DENY,    // 拒绝
    CONFIRM  // 暂停，等待用户确认
}

@Component
public class PermissionGate {

    private final Map<String, PermissionPolicy> policies = new HashMap<>();

    @PostConstruct
    void init() {
        // 图像生成工具：直接允许（无破坏性）
        policies.put("seed_dream",      PermissionPolicy.allow());
        policies.put("nano_banana2",    PermissionPolicy.allow());
        policies.put("gpt_image2",      PermissionPolicy.allow());

        // 辅助工具：直接允许
        policies.put("image_ocr_tool",  PermissionPolicy.allow());
        policies.put("prompt_opt_tool", PermissionPolicy.allow());
        policies.put("skill_read_tool", PermissionPolicy.allow());
        policies.put("list_session_files", PermissionPolicy.allow());
        policies.put("planning",        PermissionPolicy.allow());

        // ★ 新增文件工具：分级控制
        policies.put("file_read",       PermissionPolicy.allow());          // 读 = 安全
        policies.put("file_write",      PermissionPolicy.confirm("写入文件"));  // 写 = 需确认
        policies.put("file_list",       PermissionPolicy.allow());          // 列出 = 安全
        policies.put("file_delete",     PermissionPolicy.confirm("删除文件"));  // 删 = 需确认

        // ★ 新增网络工具：直接允许（只读操作）
        policies.put("web_search",      PermissionPolicy.allow());
        policies.put("web_fetch",       PermissionPolicy.allow());

        // ★ 新增检索工具：直接允许（只读操作）
        policies.put("conversation_search", PermissionPolicy.allow());
    }

    public PermissionDecision check(String toolName, Map<String, Object> params) {
        PermissionPolicy policy = policies.getOrDefault(toolName, PermissionPolicy.allow());

        // 特殊路径限制（覆盖通用策略）
        if (toolName.equals("file_write") && params.containsKey("path")) {
            String path = (String) params.get("path");
            if (path.startsWith("temp/")) {
                return PermissionDecision.ALLOW;  // temp 目录不需要确认
            }
        }

        return policy.decision();
    }
}

public record PermissionPolicy(PermissionDecision decision, String reason) {
    public static PermissionPolicy allow() {
        return new PermissionPolicy(PermissionDecision.ALLOW, "");
    }
    public static PermissionPolicy deny(String reason) {
        return new PermissionPolicy(PermissionDecision.DENY, reason);
    }
    public static PermissionPolicy confirm(String reason) {
        return new PermissionPolicy(PermissionDecision.CONFIRM, reason);
    }
}
```

### 9.2 confirm 的前端交互

当 `PermissionDecision.CONFIRM` 时，SSE 推送一个 `confirm_request` 事件：

```json
{
  "event": "confirm_request",
  "data": {
    "toolName": "file_delete",
    "reason": "Agent 请求删除文件: outputs/old_poster.png",
    "confirmId": "uuid-xxx"
  }
}
```

前端弹一个确认框，用户点击确认后，前端通过一个已有的机制（如 WebSocket 回复或 HTTP 回调）告知后端放行。这个流程在 Plan-Solve 模式的 `enable_human_in_the_loop` 中可能已有类似机制，可直接复用。

### 9.3 集成到 act() 流程

```java
// ReactImplAgent.act() 中
for (ToolCall toolCall : toolCalls) {
    PermissionDecision decision = permissionGate.check(
        toolCall.getName(), toolCall.getParams()
    );

    switch (decision) {
        case ALLOW -> executeTool(toolCall);
        case DENY  -> {
            String msg = "工具调用被拒绝: " + toolCall.getName();
            printer.send(new AgentResponse().setToolResult(msg));
            memory.add(toolMessage(ToolOutput.failed(msg)));
        }
        case CONFIRM -> {
            String confirmId = UUID.randomUUID().toString();
            printer.sendConfirmRequest(confirmId, toolCall);
            // 等待用户确认（异步回调或阻塞等待）
            boolean approved = awaitUserConfirmation(confirmId);
            if (approved) executeTool(toolCall);
        }
    }
}
```

---

## 10. 实施路线图（按优先级排序）

优先级原则：**稳定性 bug 优先 → 用户体验提升 → 新能力扩展 → 安全加固**。

### P0 — 第 1 周：PlanningAgent 确定性规划改造

> **理由**：已知不稳定 bug——用户有时看不到计划产出。修复类问题，最高优先级。

| 任务 | 工时 | 产出 |
|------|------|------|
| AgentPhase 枚举 + ToolCollection.forPhase() | 0.5d | 工具可见性控制基础设施 |
| PlanningAgent 三阶段改造 (forcedPlanning) | 1.5d | 强制规划 + 重试逻辑 |
| 降级兜底逻辑 (createFallbackPlan) | 0.5d | 单步兜底计划 |
| Plan 验证 + plan.* metrics 埋点 | 0.5d | 成功/重试/降级计数器 |
| 集成测试 + ReAct 模式回归验证 | 1d | 确保改造不影响 ReAct 模式 |

### P0 — 第 2 周：ask_user 反问机制

> **理由**：直接提升用户体验——Agent 从"硬猜"变成"不懂就问"。与 P0 规划配合——规划阶段信息不足时反问，执行阶段不再猜。

| 任务 | 工时 | 产出 |
|------|------|------|
| AgentState 扩展 (WAITING_FOR_USER) | 0.25d | 状态机新增枚举值 |
| AskUserTool 实现 | 1d | 四种问题类型的工具 |
| UserResponseRegistry + 响应端点 | 0.5d | CompletableFuture 等待 + REST 端点 |
| act() 集成 + 反问次数限制 | 0.5d | MAX_ASKS_PER_SESSION = 3 |
| 前端交互渲染（复用 confirm 通路） | 1d | select/text/file/multi_select 组件 |
| System prompt 反问规则 | 0.25d | ToolCallPrompt 追加反问约束 |
| 端到端集成测试 | 0.5d | 超时/上限/跳过多场景测试 |

### P1 — 第 3 周：Workspace 文件系统 + Offloader

> **理由**：Workspace 是 Offloader 的前置依赖，放同一周减少对接成本。打通 Agent 文件操作能力。

| 任务 | 工时 | 产出 |
|------|------|------|
| Workspace 接口定义 + CosWorkspace 实现 | 1.5d | 抽象层 + COS SDK 实现 |
| 路径安全（路径 containment）+ 测试 | 0.5d | isPathSafe() |
| 会话初始化/销毁生命周期 | 0.5d | workspace.init() / cleanupTemp() |
| FileReadTool + FileListTool | 1d | 读 + 列文件工具 |
| Offloader 实现 + 集成到 act() | 0.5d | 大内容自动卸载 |

### P1 — 第 4 周：文件写入 + WebSearch + WebFetch + 权限原型

> **理由**：文件写/删需要权限 confirm，与 PermissionGate 原型同周做；搜索工具是新能力，独立性强。

| 任务 | 工时 | 产出 |
|------|------|------|
| FileWriteTool + FileDeleteTool | 1d | 写 + 删文件工具 |
| PermissionGate 原型（文件工具权限） | 0.5d | allow/deny/confirm 策略 |
| WebSearchTool（阿里云 AI 搜索接入） | 1d | 搜索 API 对接 + QPS 限流 |
| WebFetchTool（Firecrawl 接入） | 1d | 抓取 API 对接 |
| 端到端集成测试 | 0.5d | 工具连通性测试 |

### P2 — 第 5 周：Conversation Search + 权限完善 + 上线

> **理由**：Conversation Search 依赖 MySQL 全文索引（一次 DDL），独立性强；权限体系在前周原型基础上完善。

| 任务 | 工时 | 产出 |
|------|------|------|
| MySQL 全文索引 DDL + ConversationSearchTool | 1.5d | 检索工具 + 索引 |
| PermissionGate 完整策略（所有工具） | 0.5d | 全量工具权限矩阵 |
| confirm 请求的 SSE 事件 + 前端交互 | 1d | 前端确认弹窗 |
| System prompt 更新（全部新工具） | 0.5d | ToolCallPrompt / PlanningPrompt |
| 上下文窗口预算重新校准 | 0.5d | 新工具的 token 预算 |
| 灰度发布 + 上线 | 1d | 分阶段放量 |

### 工时汇总

| 优先级 | 内容 | 工时 |
|--------|------|------|
| P0 | PlanningAgent 确定性规划 | 4d |
| P0 | ask_user 反问机制 | 4d |
| P1 | Workspace + Offloader | 4d |
| P1 | 文件写入 + 搜索工具 + 权限原型 | 4d |
| P2 | Conversation Search + 权限完善 + 上线 | 5d |
| **合计** | | **21d (~4 周)** |

> 注：前端工作（confirm 弹窗 + ask_user 交互组件 + SSE 事件处理）约 3-4d 分散在对应周，已计入各周工时。

---

## 附录 A：新增 SSE 事件类型

| 事件类型 | 说明 | 触发时机 |
|----------|------|---------|
| `plan_fallback` | 规划降级通知 | 强制规划失败，启用单步兜底时 |
| `ask_user` | Agent 发起反问 | AskUserTool 执行时 |
| `ask_user_response` | 反问已收到回复 | 用户响应后 |
| `ask_user_timeout` | 反问超时 | 60 秒无响应，使用默认值 |
| `file_read` | 文件读取结果 | FileReadTool 执行完成 |
| `file_write` | 文件写入结果 | FileWriteTool 执行完成 |
| `file_list` | 文件列表结果 | FileListTool 执行完成 |
| `file_delete` | 文件删除结果 | FileDeleteTool 执行完成 |
| `web_search` | 网络搜索结果 | WebSearchTool 执行完成 |
| `web_fetch` | 网页抓取结果 | WebFetchTool 执行完成 |
| `conversation_search` | 历史检索结果 | ConversationSearchTool 执行完成 |
| `confirm_request` | 权限确认请求 | PermissionGate 返回 CONFIRM 时 |

## 附录 B：系统提示词更新（ToolCallPrompt）

在 ToolCallPrompt 中追加新工具的引导：

```
### 反问与交互
- 需求不明确时优先使用 ask_user 反问，不要硬猜
- 每次反问必须提供 default_value，以备用户不回复
- 每轮对话最多反问 1 次，避免连续追问
- 有明确默认值时优先使用默认值

### 文件操作
- 生成图片后，用 file_list 查看工作区中的文件
- 用户要求"列出生成的文件"时，优先调用 file_list
- 不要一次性读取所有文件，先 list 再按需 read
- 写入文件时，大文件优先用 file_write，不要写到 llmResult 中

### 网络搜索
- 当需要查阅最新文档、参考设计、或获取实时信息时，使用 web_search
- 不要凭空编造参数或配置，先用 web_search 确认
- web_fetch 用于获取特定网页的详细内容，优先用于参考设计图

### 历史检索
- 当用户提到"上次"、"之前"、"继续之前的任务"时，先用 conversation_search
- 找到历史会话后，引用其中的关键决策和产出，避免重复询问
```

## 附录 C：规划提示词（PlanningPrompt）

```
你是一个任务规划器。你的**唯一职责**是将用户需求拆解为可执行的步骤。

## 规则（必须严格遵守）
1. 你必须调用 planning.create 创建计划——这是你唯一可用的工具
2. 不要尝试直接执行任务——你没有执行工具
3. 不要问用户问题——直接根据需求制定计划
4. 每个步骤必须明确、可独立执行、有清晰产出
5. 步骤数控制在 1-5 个
6. 如果需求涉及图片处理，确保步骤顺序合理（分析→优化→生成→导出）
```
