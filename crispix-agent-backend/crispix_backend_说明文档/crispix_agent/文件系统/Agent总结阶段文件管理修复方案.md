# Agent 总结阶段文件管理修复方案

> 版本：v1 / 2026-05-19
> 目标：修复 Agent 执行完成后文件信息无法正确写入 ContextMemory 的系列问题

---

## 1. 问题根因链路

当前链路（断裂点用 ❌ 标注）：

```
图像工具执行
  │ SeedDreamTool / GptImage2Tool / NanoBanana2Tool
  │ → uploadPictureResult.picName = FileUtil.mainName(originFilename)
  │                                  ↑ 去掉扩展名，如 "image_001"（无后缀）
  │ → File.fileName = "image_001"    ← 无 fileType 字段
  │ → agentContext.productFiles.add(file)
  │
  ↓ Handler 总结阶段
  extractImageUrls(agentContext)
  │ → filter: isImageFile(f.getFileName())
  │   → "image_001".endsWith(".png") == false
  │   ❌ 永远返回 false → imageUrls 为空列表
  │
  ↓ appendTurn(conversationId, query, summary, [], llm, ctx)
  │
  ↓ doAppendTurn
  │ → Turn.imageUrls = []            ← 丢失图片 URL
  │ → ContextMemory.artifacts = []   ← 从未写入（死字段）
  │
  ↓ 压缩时 buildArtifactsFromImageUrls([])
  │ → Summary.artifacts = ""         ← 跨 session 无任何文件记录
  │
  ↓ 下一 session injectContextMemory
    → <ARTIFACTS> 块为空             ← LLM 不知道历史产出了什么
```

---

## 2. 问题清单（按优先级）

### P0：图片 URL 永远无法进入 ContextMemory

| 位置 | 问题 |
|------|------|
| `ReactHandlerImpl.isImageFile(fileName)` L85-90 | 依赖文件名后缀，但生成图片 `picName` 无后缀 |
| `PlanSolveHandlerImpl.isImageFile(fileName)` L266-271 | 同上，逻辑完全重复 |
| `PictureUploadTemplate` L125 | `picName = FileUtil.mainName(originFilename)` 主动去掉扩展名 |
| `File.java` | 缺少 `fileType` 字段，无法在 DTO 层携带类型信息 |
| `SeedDreamTool` / `GptImage2Tool` / `NanoBanana2Tool` | 构建 `File` 时未传类型，`picFormat`（如 `"png"`）孤立在 `ImageToolResult` 里 |

### P0：`ContextMemory.artifacts`（结构化索引）从未使用

`ContextMemory.java` 已定义 `List<Artifact>`（含 `name/url/type/createdTurn`），但全项目无任何写入。
实际只有 `Summary.artifacts`（String）在工作，两套设计矛盾。

### P1：非图片文件（报告/文档）不进 ContextMemory

`appendTurn` 只接受 `List<String> imageUrls`，非图片的 `productFiles`（md/html/pdf 等）完全被忽略。
LLM 单轮压缩 Prompt 只喂 `userQuery + assistantSummary`，不含 `fileList`，完全靠摘要文本碰巧带 URL。

### P1：`extractImageUrls` 未过滤内部文件

Handler 组装 `fileList` 时会 `removeIf(isInternalFile)`，但 `extractImageUrls` 没有对应过滤，
搜索引擎返回的内部图片可能误入记忆层。

### P1：PlanSolve 异常终止不写记忆

IDLE（超最大迭代）/ ERROR 路径直接 `printer.send("result", 文本)` 后 `break`，
无 `appendTurn` 调用，该轮对话从记忆层消失。

### P2：SummaryAgent 文件名匹配 trim bug

`parseLlmResponse` 里计算了 `trimmedItem`，但 `if (item.equals(file.getFileName()))` 用的是未 trim 的 `item`，
带前后空格的文件名匹配失败，降级回全量 `productFiles`，非最优路径。

---

## 3. 修复方案

### 3.1 核心设计变更

```
旧：appendTurn(conversationId, query, summary, List<String> imageUrls, llm, ctx)
新：appendTurn(conversationId, query, summary, List<File> productFiles,  llm, ctx)
```

`appendTurn` 改为接受完整的 `List<File>`，内部负责分类（图片 / 文件），同时写入：
- `Turn.imageUrls` — 图片 URL 列表（保持向后兼容）
- `ContextMemory.artifacts` — 全文件结构化索引（激活死字段）

图片类型判断从"后缀"改为"URL 路径后缀 + fileType 字段"双重兜底。

---

### 3.2 改动一：`File.java` 补充 `fileType` 字段

```java
// File.java 新增字段
/** 文件类型，如 "png" / "jpg" / "md" / "html"，由工具写入，用于类型判断 */
private String fileType;
```

**涉及文件**：`src/main/java/com/jd/genie/agent/dto/File.java`

---

### 3.3 改动二：图像工具构建 File 时写入 fileType

三个图像工具（`SeedDreamTool`、`GptImage2Tool`、`NanoBanana2Tool`）在 `File.builder()` 中补充：

```java
// 修改前
File file = File.builder()
        .ossUrl(cosUrl)
        .fileName(uploadPictureResult.getPicName())    // 无后缀，如 "image_001"
        .fileSize(...)
        .description(...)
        .isInternalFile(false)
        .build();

// 修改后
File file = File.builder()
        .ossUrl(cosUrl)
        .fileName(uploadPictureResult.getPicName())
        .fileType(uploadPictureResult.getPicFormat())  // ← 新增，如 "png" / "jpg"
        .fileSize(...)
        .description(...)
        .isInternalFile(false)
        .build();
```

**涉及文件**：
- `src/main/java/com/jd/genie/agent/tool/image/SeedDreamTool.java`
- `src/main/java/com/jd/genie/agent/tool/image/GptImage2Tool.java`
- `src/main/java/com/jd/genie/agent/tool/image/NanoBanana2Tool.java`

---

### 3.4 改动三：提取逻辑抽离为公共工具类 `ProductFileHelper`

将两个 Handler 中重复的 `extractImageUrls` / `isImageFile` 删除，抽成公共方法，
同时修复图片判断逻辑：

```java
// 新建：src/main/java/com/jd/genie/agent/util/ProductFileHelper.java

public class ProductFileHelper {

    private static final Set<String> IMAGE_TYPES = Set.of(
            "jpg", "jpeg", "png", "gif", "webp", "bmp", "svg", "heic");

    /**
     * 从 agentContext 提取所有非内部产出文件（过滤 isInternalFile）。
     */
    public static List<File> extractProductFiles(AgentContext agentContext) {
        if (CollectionUtils.isEmpty(agentContext.getProductFiles())) {
            return Collections.emptyList();
        }
        return agentContext.getProductFiles().stream()
                .filter(f -> f != null && !Boolean.TRUE.equals(f.getIsInternalFile()))
                .collect(Collectors.toList());
    }

    /**
     * 判断 File 是否为图片类型。
     * 优先级：fileType 字段 > ossUrl/domainUrl 路径后缀 > fileName 后缀
     */
    public static boolean isImageFile(File f) {
        if (f == null) return false;
        // 1. fileType 字段（最可靠）
        if (StringUtils.isNotBlank(f.getFileType())) {
            return IMAGE_TYPES.contains(f.getFileType().toLowerCase());
        }
        // 2. URL 路径后缀（URL 由服务端控制，通常含真实后缀）
        String url = f.getOssUrl() != null ? f.getOssUrl() : f.getDomainUrl();
        if (StringUtils.isNotBlank(url)) {
            String ext = extractExtension(url);
            if (IMAGE_TYPES.contains(ext)) return true;
        }
        // 3. fileName 后缀（最后兜底，生成图片无后缀时 false）
        return StringUtils.isNotBlank(f.getFileName())
                && IMAGE_TYPES.contains(extractExtension(f.getFileName()));
    }

    private static String extractExtension(String path) {
        if (path == null) return "";
        int q = path.indexOf('?');
        if (q > 0) path = path.substring(0, q);   // 去掉 query string
        int dot = path.lastIndexOf('.');
        if (dot < 0 || dot >= path.length() - 1) return "";
        return path.substring(dot + 1).toLowerCase();
    }
}
```

**涉及文件**：新建 `src/main/java/com/jd/genie/agent/util/ProductFileHelper.java`

---

### 3.5 改动四：修改 `appendTurn` 签名，接受 `List<File>`

```java
// ConversationContextMemoryService.java

// 修改前
public void appendTurn(String conversationId, String userQuery, String assistantText,
                       List<String> imageUrls, LLM llm, AgentContext agentContext)

// 修改后
public void appendTurn(String conversationId, String userQuery, String assistantText,
                       List<File> productFiles, LLM llm, AgentContext agentContext)
```

`doAppendTurn` 内部分类处理：

```java
private void doAppendTurn(String conversationId, String userQuery, String assistantText,
                           List<File> productFiles, LLM llm, AgentContext agentContext) {

    // ... 加载 memory，构建 newTurn ...

    // 分类产出文件
    List<String> imageUrls = new ArrayList<>();
    List<ContextMemory.Artifact> turnArtifacts = new ArrayList<>();

    if (productFiles != null) {
        for (File f : productFiles) {
            String url = f.getDomainUrl() != null ? f.getDomainUrl() : f.getOssUrl();
            if (url == null) continue;

            String type = ProductFileHelper.isImageFile(f) ? "image" : "file";
            String name = StringUtils.defaultIfBlank(f.getFileName(), url);

            turnArtifacts.add(ContextMemory.Artifact.builder()
                    .name(name)
                    .url(url)
                    .type(type)
                    .createdTurn(memory.getTotalTurns() + 1)
                    .build());

            if ("image".equals(type)) {
                imageUrls.add(url);
            }
        }
    }

    // 写入 Turn（保持 imageUrls 向后兼容）
    ContextMemory.Turn newTurn = ContextMemory.Turn.builder()
            .turnIndex(memory.getTotalTurns() + 1)
            .userMessage(userQuery)
            .assistantSummary(safeAssistant)
            .imageUrls(imageUrls)
            .turnTokens(turnTokens)
            .createdAt(LocalDateTime.now().format(ISO_FMT))
            .build();

    // 写入顶层 artifacts 索引（结构化，永久保留）
    memory.getArtifacts().addAll(turnArtifacts);

    // ... 后续滑动窗口、preferences、tokenStats、saveMemory ...
}
```

---

### 3.6 改动五：单轮压缩 Prompt 附带本轮文件列表

当前 Prompt 只有 `userQuery + assistantSummary`，LLM 必须靠正文猜 URL。
改为显式注入本轮文件信息：

```java
// 单轮压缩 Prompt 末尾追加
private String buildSingleTurnPrompt(ContextMemory.Turn turn, List<ContextMemory.Artifact> artifacts) {
    StringBuilder sb = new StringBuilder(SINGLE_TURN_COMPRESS_PROMPT
            .replace("{{userQuery}}", turn.getUserMessage())
            .replace("{{assistantSummary}}", turn.getAssistantSummary()));

    if (!artifacts.isEmpty()) {
        sb.append("\n\n本轮产出文件（必须完整保留到 artifacts 字段）：\n");
        for (ContextMemory.Artifact a : artifacts) {
            sb.append("• [").append(a.getType()).append("] ")
              .append(a.getName()).append(" → ").append(a.getUrl()).append("\n");
        }
    }
    return sb.toString();
}
```

**涉及文件**：`ConversationContextMemoryService.java`，`callLlmCompressSingleTurn` 方法

---

### 3.7 改动六：注入时使用结构化 `artifacts` 索引

`buildSystemPromptMemoryBlock` 的 `<ARTIFACTS>` 块优先使用 `ContextMemory.artifacts` 列表（结构化），
`Summary.artifacts`（压缩文本）作为补充：

```java
private String buildArtifactsBlock(ContextMemory ctx) {
    StringBuilder sb = new StringBuilder();

    // 结构化索引（来自顶层 List<Artifact>）
    if (!ctx.getArtifacts().isEmpty()) {
        // 按类型分组展示，图片在前
        ctx.getArtifacts().stream()
            .sorted(Comparator.comparing(a -> !"image".equals(a.getType())))
            .forEach(a -> sb.append("• [").append(a.getType()).append("] ")
                            .append(a.getName()).append(" - ").append(a.getUrl())
                            .append(" (Turn ").append(a.getCreatedTurn()).append(")\n"));
    }

    // 补充压缩摘要中的 artifacts 文本
    if (StringUtils.isNotBlank(ctx.getSummary().getArtifacts())) {
        if (sb.length() > 0) sb.append("\n[历史摘要中的产出物]\n");
        sb.append(ctx.getSummary().getArtifacts());
    }

    return sb.toString().trim();
}
```

**涉及文件**：`ConversationContextMemoryService.java`，`buildSystemPromptMemoryBlock` 方法

---

### 3.8 改动七：Handler 更新调用方式

```java
// ReactHandlerImpl.java（PlanSolveHandlerImpl 同理）

// 修改前
List<String> imageUrls = extractImageUrls(agentContext);
contextMemoryService.appendTurn(request.getAppId(), request.getQuery(),
        result.getTaskSummary(), imageUrls, executor.getLlm(), agentContext);

// 修改后（删除 extractImageUrls / isImageFile，改用公共工具）
List<File> productFiles = ProductFileHelper.extractProductFiles(agentContext);
contextMemoryService.appendTurn(request.getAppId(), request.getQuery(),
        result.getTaskSummary(), productFiles, executor.getLlm(), agentContext);
```

---

### 3.9 改动八：PlanSolve 异常终止路径补写记忆

```java
// PlanSolveHandlerImpl.java

// IDLE 路径（超最大迭代）
if (planning.getState() == AgentState.IDLE || executor.getState() == AgentState.IDLE) {
    String msg = "达到最大迭代次数，任务终止。";
    agentContext.getPrinter().send("result", msg);
    // ← 新增：即使异常终止也记录已执行内容
    List<File> productFiles = ProductFileHelper.extractProductFiles(agentContext);
    contextMemoryService.appendTurn(request.getAppId(), request.getQuery(),
            msg, productFiles, executor.getLlm(), agentContext);
    break;
}

// ERROR 路径（同理）
if (planning.getState() == AgentState.ERROR || executor.getState() == AgentState.ERROR) {
    String msg = "任务执行异常，请联系管理员，任务终止。";
    agentContext.getPrinter().send("result", msg);
    List<File> productFiles = ProductFileHelper.extractProductFiles(agentContext);
    contextMemoryService.appendTurn(request.getAppId(), request.getQuery(),
            msg, productFiles, executor.getLlm(), agentContext);
    break;
}
```

---

### 3.10 改动九：修复 SummaryAgent 文件名 trim bug

```java
// SummaryAgent.java parseLlmResponse

// 修改前
for (String item : fileNames) {
    String trimmedItem = item.trim();   // 算了 trimmedItem 但没用
    productFiles.stream()
            .filter(f -> item.equals(f.getFileName()))  // ← bug：用 item 而非 trimmedItem
            .findFirst()
            .ifPresent(matchedFiles::add);
}

// 修改后
for (String item : fileNames) {
    String trimmedItem = item.trim();
    productFiles.stream()
            .filter(f -> trimmedItem.equals(f.getFileName()))  // ← 修复
            .findFirst()
            .ifPresent(matchedFiles::add);
}
```

---

## 4. 改动文件汇总

| 优先级 | 文件 | 改动说明 |
|--------|------|----------|
| P0 | `agent/dto/File.java` | 新增 `fileType` 字段 |
| P0 | `tool/image/SeedDreamTool.java` | `File.builder()` 补 `fileType(picFormat)` |
| P0 | `tool/image/GptImage2Tool.java` | 同上 |
| P0 | `tool/image/NanoBanana2Tool.java` | 同上 |
| P0 | `agent/util/ProductFileHelper.java` | **新建**：统一图片判断 + 文件提取工具类 |
| P0 | `service/ConversationContextMemoryService.java` + `service/impl/ConversationContextMemoryServiceImpl.java` | `appendTurn` 改签名；`doAppendTurn` 写入 `artifacts`；压缩 Prompt 附带文件；注入优先用结构化 artifacts |
| P0 | `service/impl/ReactHandlerImpl.java` | 改用 `ProductFileHelper.extractProductFiles`，删除重复方法 |
| P0 | `service/impl/PlanSolveHandlerImpl.java` | 同上，IDLE/ERROR 路径补 `appendTurn` |
| P2 | `agent/agent/SummaryAgent.java` | 修复 `parseLlmResponse` trim bug |

---

## 5. 执行阶段拆分

### 阶段 A：补充 fileType（1-2小时）
改动一 + 改动二：`File.java` 加字段 + 三个图像工具写入 `fileType`。
> 验证方式：`productFiles` 中图片的 `fileType` 字段不为空

### 阶段 B：抽取公共工具类（0.5小时）
改动三：新建 `ProductFileHelper`。
> 验证方式：单元测试 `isImageFile` 覆盖无后缀文件名 + ossUrl 路径后缀

### 阶段 C：改造 appendTurn（2-3小时）
改动四 + 五 + 六：核心链路重构，`List<File>` 入参、写 artifacts 索引、压缩 Prompt 带文件。
> 验证方式：DB 中 `memory_json.artifacts` 数组不为空；`summary.artifacts` 有文件 URL

### 阶段 D：Handler + 异常路径（1小时）
改动七 + 八：Handler 改调用方式，PlanSolve 异常终止补写记忆。
> 验证方式：连续对话后 Redis/DB 中能查到图片 URL；IDLE 路径也写入记录

### 阶段 E：修复 SummaryAgent bug（0.5小时）
改动九：一行 trim 修复。
> 验证方式：LLM 返回带空格文件名时 fileList 正确匹配

---

## 6. 验收标准

```
✓ SeedDream 生成图片后，memory_json.artifacts 中能查到该图片 URL（非空列表）
✓ 连续 3 轮均有图片产出，再发起新 session，<ARTIFACTS> 块包含前 3 轮图片
✓ ReportTool 生成 md 文件，memory_json.artifacts 中能查到该文件（type="file"）
✓ 超过 max_recent_turns 触发滑动窗口压缩，Summary.artifacts 中保留了被压缩轮的 URL
✓ PlanSolve IDLE/ERROR 终止后，DB 中 conversation_context_memory 行 total_turns 递增
✓ productFiles 中 isInternalFile=true 的文件不出现在 ContextMemory.artifacts 中
```
