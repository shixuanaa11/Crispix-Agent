# 图片资产 fileId 化改造方案

> **状态**：方案设计 v1（待评审）  
> **作者**：AI Agent + 团队评审  
> **基线日期**：2026-05-28  
> **关联文档**：`上下文记忆持久化方案.md`、`tool-design` skill、`filesystem-context` skill、`context-fundamentals` skill

---

## 0. TL;DR

把 Agent 与图像类工具之间传递的 "图片 URL" 全部替换为系统级稳定 ID `fileId`，从根上解决"LLM 拼错 URL、URL 在多轮历史中冗余堆积、视觉通道与文本通道不一致"三大顽疾。

- **核心动作**：4 个图像工具的入参 `image_input / imageUrl` 改为 `image_file_ids / image_file_id`；工具产出图自动注册到 `picture` 表拿 fileId；System Prompt 顶部维护 `<session_files>` manifest；message history 不再出现完整 URL。
- **辅助动作**：新增 1 个查询工具 `list_session_files`，让 LLM 在 manifest 被压缩或丢失时仍能查到可用文件清单。
- **预估收益**：每张图节省 80-150 字节 × 历史轮数 ≈ 多轮对话可节省 1K-5K tokens；工具调用准确率显著提升；URL 签名化成为可能。
- **预估成本**：4 个工具 schema + 4 个工具产出注册 + manifest 注入 + 1 个新工具 + 3 处历史注入清理，工作量约 3 天。

---

## 1. 背景与问题域

### 1.1 现状回顾

**用户上传图片链路**（已存在）：

```
前端上传图 → PictureService.uploadPicture(...)
           → 入库 picture 表 (id=file_<uuid32>)
           → 返回 fileId
前端调用 /agent → 携带 fileIds 数组
后端 MultiAgentServiceImpl.buildUploadFiles(fileIds)
           → PictureService.getPicturesByFileIds(fileIds)
           → 转 FileInformation 列表
           → 进 AgentContext.uploadFiles
```

**Agent 调用图像工具链路**（问题集中地）：

```
LLM 看到 user message 文本里写着 "URL: https://cos.crispix.fun/..."
LLM 决定调用 seedDream_image_editing_tool
LLM 生成参数：image_input = ["https://cos.crispix.fun/..."]
工具内部直接拿 URL 调底层 API
工具产出新图 → 上传到 COS → 拿 cosUrl
工具把 cosUrl 塞进 agentContext.productFiles
LLM 看到工具返回 "编辑后图像链接: https://..."
下一轮 LLM 又要从文本里抽 URL 拼工具参数...
```

**历史轮注入链路**：

```
新路径 (ConversationContextMemoryService.injectContextMemory):
  turn.userUploadedImages -> message.imageUrls (视觉 part)
                          -> message.content 追加 "URL: ..." 文本

Legacy 路径 (AgentSessionMemoryService.loadPriorTurnMessages):
  session.attachments(fileIds) -> URLs -> Message.userMessageWithImages(uq, urls)
                              -> message.content 追加 "URL: ..." 文本（v1 修复）
```

### 1.2 三个核心痛点

#### 痛点 1：URL 在 history 中重复堆积（违反 signal-density）

参考 `context-fundamentals` Gotcha 1：

> Apply the signal-density test: redundant content does not merely waste tokens — it actively dilutes attention from high-signal content.

每条携图 user message 的 content 里都要拼一遍完整 URL，平均 80-150 字节 ≈ 60-100 tokens。N 轮对话累计：

| 多轮场景 | URL 重复占用 token 估算 |
|---|---|
| 3 轮 × 1 张图 | ~300 tokens |
| 5 轮 × 2 张图 | ~1000 tokens |
| 10 轮 × 3 张图（典型设计场景） | ~3000-5000 tokens |

这些 token 直接挤占 LLM 注意力预算，且对模型决策几乎不产生增量信号。

#### 痛点 2：LLM 容易拼错/丢失 URL（违反 tool-design 一致性）

参考 `tool-design` Gotcha：

> Every ambiguity becomes a potential failure mode that no amount of prompt engineering can fix.

LLM 处理 URL 字符串的失败模式（线上已观察到）：
- 字符截断（特别是 query string 长的）
- 转义错误（`&amp;` vs `&`）
- 张冠李戴（多张图时选错 URL）
- 视觉通道感知到图但文本通道里 URL 缺失（详见痛点 3）

#### 痛点 3：双通道传参，但 LLM 不能跨通道（架构性歧义）

```
┌─────────────────────────────────────┐
│ image_url part  → LLM 看到图        │ ← 视觉通道
│ content text    → LLM 读到 URL 字符串│ ← 文本通道
└─────────────────────────────────────┘

LLM 的工具调用参数生成器只能从 文本通道 提取字符串。
即使视觉通道把图喂得很清楚，LLM 也无法"看图说出 URL"。
```

这正是为什么需要在 `content` 里**同时**写 URL——但这只是补丁，不是终态设计。

#### 痛点 4（衍生）：URL 安全性受限

当前 URL 是永久公共可访问的 OSS URL，写在 history 里意味着：
- 无法切换为临时签名 URL（签名一过期 history 就废了）
- 无法做权限校验（URL 泄漏即文件泄漏）
- 无法做访问审计（不知道谁在何时通过哪条 message 调了哪张图）

### 1.3 现有基建可复用度

**好消息**：核心能力都已具备，无需新建底层。

| 能力 | 实现位置 | 状态 |
|---|---|---|
| `fileId` 全局唯一稳定 ID（`file_<uuid32>`） | `PictureService.uploadPicture` | ✅ 已有 |
| fileId → URL 批量查询 | `PictureService.getImageUrlsByFileIds` | ✅ 已有 |
| fileId → Picture 完整实体批量查询 | `PictureService.getPicturesByFileIds` | ✅ 已有 |
| 任意 URL → fileId（含上传 OSS + 入库） | `PictureService.convertImageUrlToFileId` | ✅ 已有 |
| 多 URL → fileIds 批量 | `PictureService.convertImageUrlsToFileIds` | ✅ 已有 |
| fileId → Attachment（带 name/type） | `PictureService.resolveUserAttachmentsByFileIds` | ✅ 已有 |

**缺口**（本方案补齐）：

- `File` / `FileInformation` DTO 没有 `fileId` 字段
- 4 个图像工具的入参 schema 还在用 URL
- 产出图没有自动注册 fileId
- 没有 `<session_files>` manifest 的渲染逻辑
- 没有 `list_session_files` 查询工具

---

## 2. 设计目标与原则

### 2.1 目标

1. **LLM context 中不再出现完整 URL 字符串**（最终态；过渡期允许）
2. **所有图像类工具的入参统一为 fileId**（`image_file_ids: array<string>` / `image_file_id: string`）
3. **所有 Agent 产出图自动获得 fileId**（统一进 `picture` 表）
4. **历史轮注入用 fileId 引用**，不再嵌 URL 文本
5. **保留兼容期**：工具内部对 URL 形式入参做识别与降级，避免改造期间崩溃

### 2.2 设计原则（参考 skill）

| 原则 | 来源 skill | 本方案体现 |
|---|---|---|
| 关键信息放在 U 型曲线高位 | context-fundamentals | manifest 注入 System Prompt **结尾**（KV cache 友好 + 注意力高） |
| 工具描述无歧义 | tool-design | `image_file_id` 描述明确："必须是 `file_xxxxxx` 格式的 fileId，不要传 URL" |
| 工具参数命名一致 | tool-design Gotcha 4 | 所有图像工具统一字段名 `image_file_id` / `image_file_ids` |
| Just-in-time retrieval | filesystem-context | `list_session_files` 工具按需查询，URL 不预加载 |
| 强标识符优于弱标识符 | context-fundamentals | `file_abc123` 是强标识符（短、唯一、不会拼错） |

---

## 3. 方案详细设计

### 3.1 数据模型变更

#### 3.1.1 `File` DTO 增加 `fileId`

文件：`src/main/java/com/jd/genie/agent/dto/File.java`

```java
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class File {
    /** 全局稳定 ID（file_<uuid32>）。Agent 产出图工具调用 PictureService.convertImageUrlToFileId 后填充。 */
    private String fileId;          // ← 新增

    private String ossUrl;
    private String domainUrl;
    private String fileName;
    // ... 其他字段不变
}
```

#### 3.1.2 `FileInformation` DTO 增加 `fileId`

文件：`src/main/java/com/jd/genie/model/dto/FileInformation.java`

```java
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class FileInformation {
    private String fileId;          // ← 新增

    private String fileName;
    private String fileDesc;
    private String ossUrl;
    // ... 其他字段不变
}
```

`MultiAgentServiceImpl.convertPictureToFileInformation` 同步填充：

```java
private FileInformation convertPictureToFileInformation(Picture picture) {
    return FileInformation.builder()
            .fileId(picture.getId())   // ← 新增
            .fileName(picture.getName())
            .ossUrl(picture.getUrl())
            // ...
            .build();
}
```

#### 3.1.3 `ContextMemory.TurnImage` 已包含 `fileId`（无需改）

`上下文记忆持久化方案.md` v5 已定义：

```java
public static class TurnImage {
    private String url;
    private String name;
    private String fileId;   // 已存在
}
```

之前因为 `agentContext.uploadFiles` 里 `FileInformation` 没 `fileId` 所以一直没写入；本次 3.1.2 改完后，`ConversationContextMemoryService.doAppendTurn` 收集 `userUploadedImages` 时把 `fi.getFileId()` 一并填进去。

### 3.2 工具 Schema 改造

#### 3.2.1 字段命名约定

| 旧字段 | 新字段 | 类型 | 描述模板 |
|---|---|---|---|
| `image_input: array<string>` (URL 数组) | `image_file_ids: array<string>` | `array<string>` | "图片 fileId 列表，每个元素是 `file_xxxxxx` 格式的稳定 ID（不是 URL）。可从 `<session_files>` manifest 或 `list_session_files` 工具的返回中获取。" |
| `imageUrl: string` (单 URL) | `image_file_id: string` | `string` | "图片 fileId，`file_xxxxxx` 格式的稳定 ID（不是 URL）。" |

#### 3.2.2 4 个工具的具体改造

##### A. `seedDream_image_editing_tool`

文件：`src/main/java/com/jd/genie/agent/tool/image/SeedDreamTool.java`

```java
@Override
public Map<String, Object> toParams() {
    // image_file_ids 参数（fileId 数组）
    Map<String, Object> imageInputParam = new HashMap<>();
    imageInputParam.put("type", "array");
    imageInputParam.put("description",
        "输入参考图的 fileId 数组（不是 URL）。每个元素必须是 `file_xxxxxx` 格式，" +
        "可从 System Prompt 的 <session_files> manifest 中读取，或调用 list_session_files 工具查询。" +
        "示例：[\"file_a1b2c3...\", \"file_d4e5f6...\"]。即使只传 1 张也必须用数组格式。");
    imageInputParam.put("minItems", 1);
    Map<String, Object> imageInputItem = new HashMap<>();
    imageInputItem.put("type", "string");
    imageInputItem.put("pattern", "^file_[a-zA-Z0-9]+$");   // 校验 fileId 格式
    imageInputParam.put("items", imageInputItem);

    // ... prompt / size / aspect_ratio 不变

    Map<String, Object> properties = new HashMap<>();
    properties.put("prompt", imagePromptParam);
    properties.put("image_file_ids", imageInputParam);  // ← key 改名
    properties.put("size", size);
    properties.put("aspect_ratio", aspect_ratio);

    parameters.put("properties", properties);
    parameters.put("required", Arrays.asList("prompt", "image_file_ids", "aspect_ratio", "size"));
    return parameters;
}

@Override
public Object execute(Object input) {
    Map<String, Object> params = (Map<String, Object>) input;
    // 兼容期：支持新旧两种字段
    List<String> rawList = resolveImageInputs(params);

    // fileId → URL 解析（兼容 URL 入参作为过渡 fallback）
    List<String> imageInputList = resolveFileIdsToUrls(rawList);

    // ... 其余逻辑不变，调底层 API 用 imageInputList
    
    // 产出注册 fileId
    String producedFileId = registerProducedAsFileId(cosUrl, uploadPictureResult);
    File file = File.builder()
            .fileId(producedFileId)        // ← 新增
            .ossUrl(cosUrl)
            // ...
            .build();
    
    // llmResult 返回 fileId 而非裸 URL
    return ToolOutput.builder()
            .llmResult(String.format(
                "seedDream 编辑成功。产出图 file_id=%s, 文件名=%s。" +
                "（后续调用其他图像工具时请使用此 file_id；URL 已挂载到 manifest）",
                producedFileId, uploadPictureResult.getPicName()))
            // ...
            .build();
}

/**
 * 兼容期：优先取 image_file_ids，降级读老字段 image_input。
 * 一旦兼容期结束（约 2 周）可删除 fallback 分支。
 */
@SuppressWarnings("unchecked")
private List<String> resolveImageInputs(Map<String, Object> params) {
    Object v = params.get("image_file_ids");
    if (v == null) {
        v = params.get("image_input");   // 兼容旧字段
        if (v != null) {
            log.warn("{} 工具 {} 收到旧字段 image_input，建议 LLM 使用 image_file_ids",
                agentContext.getRequestId(), getName());
        }
    }
    return v == null ? Collections.emptyList() : (List<String>) v;
}

/**
 * fileId → URL，混合输入兼容：
 * - "file_xxx..." 走 PictureService.getImageUrlsByFileIds
 * - "https://..." 走 fallback（旧 URL 直接透传 + 告警日志）
 */
private List<String> resolveFileIdsToUrls(List<String> raw) {
    if (raw == null || raw.isEmpty()) return Collections.emptyList();
    
    List<String> fileIds = new ArrayList<>();
    List<String> directUrls = new ArrayList<>();
    for (String s : raw) {
        if (StringUtils.isBlank(s)) continue;
        if (s.startsWith("file_")) fileIds.add(s);
        else if (s.startsWith("http")) directUrls.add(s);
        else log.warn("{} 工具 {} 收到非法图片标识 {}", agentContext.getRequestId(), getName(), s);
    }
    
    List<String> result = new ArrayList<>();
    if (!fileIds.isEmpty()) {
        PictureService picSvc = SpringContextHolder.getApplicationContext().getBean(PictureService.class);
        result.addAll(picSvc.getImageUrlsByFileIds(fileIds));
    }
    if (!directUrls.isEmpty()) {
        log.warn("{} 工具 {} 收到 URL 形式入参（兼容模式）数量={}",
            agentContext.getRequestId(), getName(), directUrls.size());
        result.addAll(directUrls);
    }
    return result;
}

private String registerProducedAsFileId(String cosUrl, UploadPictureResult ur) {
    try {
        PictureService picSvc = SpringContextHolder.getApplicationContext().getBean(PictureService.class);
        String userId = resolveCurrentUserId();  // 见 §3.3
        return picSvc.convertImageUrlToFileId(cosUrl, userId, "tool/seedDream");
    } catch (Exception e) {
        log.error("{} 工具 {} 产出图 fileId 注册失败 cosUrl={}",
            agentContext.getRequestId(), getName(), cosUrl, e);
        return null;
    }
}
```

##### B. `gptimage2_image_generation_tool`

文件：`src/main/java/com/jd/genie/agent/tool/image/GptImage2Tool.java`

同 A 的改造模板：
- `image_input` → `image_file_ids`
- `execute` 中先 fileId → URL 解析
- 产出 cosUrl → 注册 fileId → `File.fileId` 填充
- `llmResult` 返回 fileId

##### C. `nanobanana2_image_generation_tool`

文件：`src/main/java/com/jd/genie/agent/tool/image/NanoBanana2Tool.java`

同 A 的改造模板。

##### D. `image_ocr_tool`

文件：`src/main/java/com/jd/genie/agent/tool/imageOCR/ImageOcrTool.java`

特殊：单图入参 + 没有产出图（只输出文本）。

```java
// schema
Map<String, Object> imageFileIdProperty = new HashMap<>();
imageFileIdProperty.put("type", "string");
imageFileIdProperty.put("pattern", "^file_[a-zA-Z0-9]+$");
imageFileIdProperty.put("description",
    "待识别图片的 fileId（不是 URL）。`file_xxxxxx` 格式，" +
    "从 <session_files> manifest 或 list_session_files 工具获取。");
properties.put("image_file_id", imageFileIdProperty);
parameters.put("required", Arrays.asList("prompt", "image_file_id"));

// execute
String fileId = (String) params.get("image_file_id");
if (fileId == null) {
    fileId = (String) params.get("imageUrl");   // 兼容旧字段
    log.warn("收到旧字段 imageUrl，建议使用 image_file_id");
}
String imageUrl = resolveSingleFileIdToUrl(fileId);   // 同样兼容 URL 直传
```

#### 3.2.3 工具描述要点（tool-design 强约束）

每个工具的 description 顶部新增一节，明确告知 LLM：

```
【参数格式约定】
本工具接受 fileId 而不是 URL：
- fileId 格式：file_xxxxxx（小写字母+数字）
- 来源 1：System Prompt 中的 <session_files> manifest
- 来源 2：list_session_files 工具的返回结果
- 错误示范：传入 "https://cos.crispix.fun/..." 等 URL 会失败
- 正确示范：传入 "file_a1b2c3d4e5f6..."
```

### 3.3 用户身份解析（产出图归属）

`PictureService.convertImageUrlToFileId(url, userId, prefix)` 需要 `userId`。当前 `AgentContext` 没有 `userId` 字段。

#### 方案：从 conversation 反查

```java
private String resolveCurrentUserId() {
    try {
        ConversationService convSvc = SpringContextHolder.getApplicationContext()
            .getBean(ConversationService.class);
        Conversation conv = convSvc.getById(agentContext.getRequestId());  // appId == conversationId
        return conv != null && conv.getUserId() != null ? String.valueOf(conv.getUserId()) : "system";
    } catch (Exception e) {
        log.warn("解析 userId 失败，使用 system: {}", e.getMessage());
        return "system";
    }
}
```

> 更彻底的做法是在 `AgentContext` 加一个 `userId` 字段，由 Controller 入口注入。但这是优化项，本方案先不强制。

### 3.4 manifest 注入（System Prompt 高注意力位）

#### 3.4.1 manifest 格式

```markdown
<session_files>
用户上传文件：
- file_a1b2c3...: "产品白底图.png" (image/png, 1024x1024, 上传于第 1 轮)
- file_d4e5f6...: "参考图.jpg" (image/jpeg, 1920x1080, 上传于第 2 轮)

Agent 产出文件：
- file_g7h8i9...: "background_001.png" (上轮产出，来自 seedDream_image_editing_tool)
- file_j0k1l2...: "edited_v2.png" (本轮产出，来自 nanobanana2_image_generation_tool)

调用图像工具时，请直接使用上述 fileId（不要传 URL）。
</session_files>
```

#### 3.4.2 渲染逻辑

新增 `FileManifestRenderer` 工具类：`src/main/java/com/jd/genie/agent/util/FileManifestRenderer.java`

```java
public final class FileManifestRenderer {
    
    /**
     * 渲染当前会话的可用文件清单。
     * 数据源：agentContext.uploadFiles（用户上传） + agentContext.productFiles（Agent 产出）
     */
    public static String render(AgentContext ctx) {
        if (ctx == null) return "";
        
        StringBuilder sb = new StringBuilder();
        sb.append("\n<session_files>\n");
        
        // 用户上传
        boolean hasUploads = ctx.getUploadFiles() != null && !ctx.getUploadFiles().isEmpty();
        if (hasUploads) {
            sb.append("用户上传文件：\n");
            for (FileInformation fi : ctx.getUploadFiles()) {
                if (StringUtils.isBlank(fi.getFileId())) continue;
                sb.append("- ").append(fi.getFileId()).append(": \"")
                  .append(StringUtils.defaultIfBlank(fi.getFileName(), "未命名"))
                  .append("\"");
                if (StringUtils.isNotBlank(fi.getFileType())) {
                    sb.append(" (").append(fi.getFileType()).append(")");
                }
                if (StringUtils.isNotBlank(fi.getFileDesc())) {
                    sb.append(" - ").append(fi.getFileDesc());
                }
                sb.append("\n");
            }
        }
        
        // Agent 产出（过滤内部文件）
        List<File> products = ctx.getProductFiles() == null ? List.of() :
            ctx.getProductFiles().stream()
                .filter(f -> f != null
                    && !Boolean.TRUE.equals(f.getIsInternalFile())
                    && StringUtils.isNotBlank(f.getFileId()))
                .collect(Collectors.toList());
        if (!products.isEmpty()) {
            sb.append("Agent 产出文件：\n");
            for (File f : products) {
                sb.append("- ").append(f.getFileId()).append(": \"")
                  .append(StringUtils.defaultIfBlank(f.getFileName(), "未命名"))
                  .append("\"");
                if (StringUtils.isNotBlank(f.getFileType())) {
                    sb.append(" (").append(f.getFileType()).append(")");
                }
                sb.append("\n");
            }
        }
        
        if (!hasUploads && products.isEmpty()) {
            sb.append("（当前会话暂无可用文件）\n");
        }
        
        sb.append("调用图像工具时请直接使用上述 fileId（不要传 URL）。\n");
        sb.append("</session_files>\n");
        return sb.toString();
    }
}
```

#### 3.4.3 注入点

System Prompt 末尾追加（U 型曲线高注意力位置 + KV cache 友好）：

| Agent | 注入点 | 现状 |
|---|---|---|
| `PlanningAgent` | `think()` 内已有 `setSystemPrompt(snapshot.replace("{{files}}", filesStr))`，将 `filesStr` 改为 `FileManifestRenderer.render(ctx)` | ✓ 已有 hook |
| `ExecutorAgent` | 同上 | ✓ 已有 hook |
| `ReactImplAgent` | 同上 | ✓ 已有 hook |

具体改动（以 `ExecutorAgent.think()` 为例）：

```java
@Override
public boolean think() {
    // 旧实现
    // String filesStr = FileUtil.formatAllFileInfo(context.getUploadFiles(), context.getProductFiles(), true);
    
    // 新实现：用 fileId 化的 manifest
    String filesStr = FileManifestRenderer.render(context);
    
    setSystemPrompt(getSystemPromptSnapshot()
            .replace("{{files}}", filesStr)
            .replace("{{task}}", currentTask));
    // ...
}
```

> `FileUtil.formatAllFileInfo` 保留（其他场景可能在用），但 Agent 三件套切换到 `FileManifestRenderer`。

### 3.5 历史轮注入清理（不再嵌 URL 文本）

#### 3.5.1 `ConversationContextMemoryService.injectContextMemory`

文件：`src/main/java/com/jd/genie/service/ConversationContextMemoryService.java`（接口）  
实现：`src/main/java/com/jd/genie/service/impl/ConversationContextMemoryServiceImpl.java`

**当前**（上一版修复）：在 user message 文本里追加 `【历史上传的附件】URL: ...`

**改为**：只追加 fileId 引用，不写 URL

```java
for (ContextMemory.Turn turn : turnsToInject) {
    if (StringUtils.isNotBlank(turn.getUserMessage())) {
        List<ContextMemory.TurnImage> uploaded = turn.getUserUploadedImages();
        if (uploaded != null && !uploaded.isEmpty()) {
            List<String> urls = uploaded.stream()
                    .map(ContextMemory.TurnImage::getUrl)
                    .filter(StringUtils::isNotBlank)
                    .collect(Collectors.toList());
            
            // 文本里追加 fileId 引用（不再写 URL）
            StringBuilder msgText = new StringBuilder(turn.getUserMessage());
            msgText.append("\n\n【历史上传的附件 fileId】");
            for (ContextMemory.TurnImage img : uploaded) {
                if (StringUtils.isNotBlank(img.getFileId())) {
                    msgText.append(img.getFileId()).append(" ");
                }
            }
            
            if (!urls.isEmpty()) {
                agent.getMemory().addMessage(
                    Message.userMessageWithImages(msgText.toString(), urls));
            } else {
                agent.getMemory().addMessage(Message.userMessage(msgText.toString(), null));
            }
        } else {
            agent.getMemory().addMessage(Message.userMessage(turn.getUserMessage(), null));
        }
    }
    // Agent 产出图：用 fileId 引用而非 URL
    String assistantText = StringUtils.defaultString(turn.getAssistantSummary(), "（历史轮次）");
    List<ContextMemory.TurnImage> produced = turn.getProducedImages();
    if (produced != null && !produced.isEmpty()) {
        StringBuilder sb = new StringBuilder(assistantText);
        sb.append("\n（本轮产出 fileId：");
        for (ContextMemory.TurnImage img : produced) {
            sb.append(StringUtils.defaultIfBlank(img.getFileId(), "未注册")).append(" ");
        }
        sb.append("）");
        assistantText = sb.toString();
    }
    agent.getMemory().addMessage(Message.assistantMessage(assistantText, null));
}
```

> URL 仍然挂在 `Message.imageUrls`（视觉 part），让多模态模型继续能看图。但 content 文本里只引用 fileId，不暴露 URL。

#### 3.5.2 `AgentSessionMemoryService.loadPriorTurnMessages`（legacy 路径）

文件：`src/main/java/com/jd/genie/service/AgentSessionMemoryService.java`（接口）  
实现：`src/main/java/com/jd/genie/service/impl/AgentSessionMemoryServiceImpl.java`

```java
List<String> imageUrls = resolveSessionImageUrls(session);
if (imageUrls.isEmpty()) {
    messages.add(Message.userMessage(uq.trim(), null));
} else {
    // 文本里追加 fileId 引用而非 URL
    List<String> fileIds = resolveSessionFileIds(session);   // 新增
    StringBuilder msgText = new StringBuilder(uq.trim());
    msgText.append("\n\n【历史上传的附件 fileId】");
    for (String fid : fileIds) {
        msgText.append(fid).append(" ");
    }
    messages.add(Message.userMessageWithImages(msgText.toString(), imageUrls));
}

/** 从 session.attachments JSON 数组里取 fileIds（不查 URL） */
private List<String> resolveSessionFileIds(MessageSession session) {
    String attachmentsStr = session.getAttachments();
    if (StringUtils.isBlank(attachmentsStr)) return Collections.emptyList();
    try {
        List<String> fileIds = JSON.parseArray(attachmentsStr, String.class);
        return fileIds != null ? fileIds : Collections.emptyList();
    } catch (Exception e) {
        return Collections.emptyList();
    }
}
```

#### 3.5.3 `BaseAgent.buildQueryWithAttachments`

文件：`src/main/java/com/jd/genie/agent/agent/BaseAgent.java`

**当前**：把完整 URL 拼到 query 后

**改为**：只拼 fileId 引用，URL 由 manifest 统一提供

```java
protected String buildQueryWithAttachments(String query) {
    if (context == null || context.getUploadFiles() == null || context.getUploadFiles().isEmpty()) {
        return query;
    }

    StringBuilder attachmentDesc = new StringBuilder();
    attachmentDesc.append("\n\n【本轮上传的附件 fileId】\n");
    for (FileInformation file : context.getUploadFiles()) {
        if (StringUtils.isBlank(file.getFileId())) continue;
        attachmentDesc.append("- ").append(file.getFileId());
        if (StringUtils.isNotBlank(file.getFileName())) {
            attachmentDesc.append(" (").append(file.getFileName()).append(")");
        }
        attachmentDesc.append("\n");
    }
    attachmentDesc.append("详细信息见 System Prompt 中的 <session_files>。\n");

    return query + attachmentDesc;
}
```

### 3.6 新增工具：`list_session_files`

文件：`src/main/java/com/jd/genie/agent/tool/common/ListSessionFilesTool.java`

#### 3.6.1 用途定位

- **不是主路径**：正常情况下 LLM 直接从 manifest 读 fileId 即可
- **兜底场景**：
  - 历史 context 被强制压缩，manifest 被裁掉
  - LLM 不信任 manifest，主动二次验证
  - Sub-agent 启动后 manifest 还没刷新

#### 3.6.2 工具实现

```java
@Slf4j
@Data
@Component
public class ListSessionFilesTool implements BaseTool {

    private AgentContext agentContext;

    @Override
    public String getName() {
        return "list_session_files";
    }

    @Override
    public String getDescription() {
        return "查询当前会话可用的所有文件（用户上传 + Agent 产出）。" +
               "返回 fileId 列表与元信息（名称、类型、来源、所属轮次）。" +
               "调用场景：调用图像工具前不确定有哪些 fileId 可用、或 <session_files> 信息被裁剪时。" +
               "返回格式：JSON 数组，每项 {fileId, name, type, source: \"user_upload\"|\"produced\"}。";
    }

    @Override
    public Map<String, Object> toParams() {
        // 无参数（也可加 filter: "user_upload" | "produced" | "all"）
        Map<String, Object> parameters = new HashMap<>();
        parameters.put("type", "object");
        parameters.put("properties", new HashMap<>());
        parameters.put("required", Collections.emptyList());
        return parameters;
    }

    @Override
    public Object execute(Object input) {
        List<Map<String, Object>> result = new ArrayList<>();
        
        // 用户上传
        if (agentContext.getUploadFiles() != null) {
            for (FileInformation fi : agentContext.getUploadFiles()) {
                if (StringUtils.isBlank(fi.getFileId())) continue;
                Map<String, Object> item = new HashMap<>();
                item.put("fileId", fi.getFileId());
                item.put("name", fi.getFileName());
                item.put("type", fi.getFileType());
                item.put("source", "user_upload");
                result.add(item);
            }
        }
        
        // Agent 产出
        if (agentContext.getProductFiles() != null) {
            for (File f : agentContext.getProductFiles()) {
                if (f == null || Boolean.TRUE.equals(f.getIsInternalFile())) continue;
                if (StringUtils.isBlank(f.getFileId())) continue;
                Map<String, Object> item = new HashMap<>();
                item.put("fileId", f.getFileId());
                item.put("name", f.getFileName());
                item.put("type", f.getFileType());
                item.put("source", "produced");
                result.add(item);
            }
        }
        
        return ToolOutput.builder()
                .llmResult(JSON.toJSONString(result))
                .build();
    }
}
```

#### 3.6.3 注册

`ToolCollection` 自动扫描 `@Component` 即可，无需手动注册。

### 3.7 不引入 `get_file_url` 工具的理由

理论上可以加一个 `get_file_url(fileId) → url` 工具，但**反对**：

1. **LLM 永远不需要知道 URL**：URL 是工具内部的实现细节，对 LLM 完全透明即可
2. **URL 暴露给 LLM 反而是后退**：等于又把 URL 字符串塞回 history，违背本次改造目标
3. **多余的 round-trip**：LLM 无非是要把 fileId 传给图像工具，工具内部已经能解 URL，何必让 LLM 当中间人

---

## 4. 落地步骤（按依赖顺序）

### Phase 1：基建准备（0.5 天）

| 步骤 | 文件 | 说明 |
|---|---|---|
| 1.1 | `File.java` | 加 `fileId` 字段 |
| 1.2 | `FileInformation.java` | 加 `fileId` 字段 |
| 1.3 | `MultiAgentServiceImpl.convertPictureToFileInformation` | 填充 `fileId` |
| 1.4 | `FileManifestRenderer.java`（新文件） | manifest 渲染器 |
| 1.5 | `ListSessionFilesTool.java`（新文件） | 查询工具 |

**自测**：起服务，确认 `FileInformation.fileId` 有值。

### Phase 2：工具改造（1.5 天）

| 步骤 | 文件 | 改造点 |
|---|---|---|
| 2.1 | `SeedDreamTool.java` | schema + execute + 产出注册 |
| 2.2 | `GptImage2Tool.java` | 同上 |
| 2.3 | `NanoBanana2Tool.java` | 同上 |
| 2.4 | `ImageOcrTool.java` | schema（单图）+ execute |

**自测**：用 Postman 直接调一次每个工具，确认 `image_file_ids` 入参可解析、产出图返回 fileId。

### Phase 3：注入链路改造（0.5 天）

| 步骤 | 文件 | 改造点 |
|---|---|---|
| 3.1 | `BaseAgent.buildQueryWithAttachments` | 只拼 fileId，不拼 URL |
| 3.2 | `PlanningAgent.think` | manifest 注入 |
| 3.3 | `ExecutorAgent.think` | manifest 注入 |
| 3.4 | `ReactImplAgent.think` | manifest 注入 |
| 3.5 | `ConversationContextMemoryService.injectContextMemory` | history 不再拼 URL |
| 3.6 | `AgentSessionMemoryService.loadPriorTurnMessages` | history 不再拼 URL |
| 3.7 | `ConversationContextMemoryService.doAppendTurn` | `TurnImage.fileId` 填充 |

**自测**：跑一次多轮对话，看 message.content 里没有完整 URL，但有 fileId 引用。

### Phase 4：兼容期观察（1-2 周）

- 保留所有 fallback 分支（旧字段名、URL 直传）
- 日志监控告警：`grep "建议 LLM 使用 image_file_ids" logs/`
- 统计 LLM 误用旧字段/URL 的频率
- 兼容期到期后清理 fallback 代码

### Phase 5：清理（0.5 天）

| 步骤 | 操作 |
|---|---|
| 5.1 | 删除工具内的 `params.get("image_input")` fallback 分支 |
| 5.2 | 删除 `resolveFileIdsToUrls` 内的 `"http"` 分支 |
| 5.3 | 验证清理后无报错 |

---

## 5. 风险与缓解

| 风险 | 概率 | 影响 | 缓解 |
|---|---|---|---|
| LLM 看不懂新 schema，仍传 URL | 中 | 工具调用失败 | 兼容期保留 URL 直传 fallback + 工具描述写明白 |
| 工具产出 fileId 注册失败（PictureService 抛错） | 低 | 产出图无 fileId | catch 异常 → `File.fileId = null`，manifest 不渲染该项；工具仍可用 URL 返回 |
| Picture 表写入压力 | 低 | DB 慢 | 异步写入 / 批量提交（PictureService 内部优化） |
| manifest 在多 Agent 间不同步（子 Executor 没刷新） | 中 | LLM 看到旧 fileId | think() 每轮重新渲染 manifest（已是当前实现） |
| 历史 message 反序列化兼容性 | 低 | 启动失败 | `ContextMemory` 已加 `@JsonIgnoreProperties(ignoreUnknown=true)` |
| 多张同名图覆盖 | 中 | fileId 不变但内容变 | `convertImageUrlToFileId` 已是 "每次新 UUID"，不存在覆盖问题 |
| 兼容期日志噪音 | 低 | 日志膨胀 | 用 `log.warn` + 限频 |

---

## 6. 验证清单

### 6.1 单元 / 集成测试

- [ ] `FileManifestRenderer.render()` 在 3 种场景（无文件、仅上传、上传+产出）下输出正确
- [ ] `SeedDreamTool` 在 `image_file_ids` 入参下能正确解析 URL
- [ ] `SeedDreamTool` 在 `image_input`（旧字段）入参下仍能工作（兼容期）
- [ ] `SeedDreamTool` 在 URL 直传入参下仍能工作（兼容期）
- [ ] 产出图 `File.fileId` 非空且能在 `picture` 表查到

### 6.2 端到端验证

| 场景 | 期望行为 |
|---|---|
| 用户上传 1 张图，第 1 轮要求改图 | LLM 调用 `seedDream_image_editing_tool`，入参 `image_file_ids=["file_xxx"]`；产出图自动注册 fileId |
| 上轮产出图，第 2 轮要求再次基于产出图修改 | LLM 从 manifest 读到产出 fileId，正确传入工具 |
| 第 3 轮用 OCR 工具识别用户上传图 | LLM 调用 `image_ocr_tool`，入参 `image_file_id="file_xxx"` |
| 第 5 轮触发 forced 档强制压缩 | 压缩后 manifest 仍能从 `recentTurns[].userUploadedImages` / `producedImages` 重建 fileId |
| `list_session_files` 主动查询 | 返回 user_upload + produced 全集 |

### 6.3 性能 / Token 监控

- [ ] 5 轮 × 2 张图场景，message history token 总数对比改造前 ≥ 减少 30%
- [ ] LLM 工具调用首次成功率（无重试）对比改造前 ≥ 提升 10%

---

## 7. 兼容性矩阵

| 入参形式 | Phase 2 期间 | Phase 5 清理后 |
|---|---|---|
| `image_file_ids: ["file_xxx"]` | ✅ 正常 | ✅ 正常 |
| `image_input: ["file_xxx"]`（旧字段+新值） | ⚠ 告警 + 正常 | ❌ 报错 |
| `image_input: ["https://..."]`（旧字段+旧值） | ⚠ 告警 + 正常 | ❌ 报错 |
| `image_file_ids: ["https://..."]`（新字段+旧值） | ⚠ 告警 + 正常 | ❌ 报错 |

历史数据（`conversation_context_memory` 中老 JSON 不含 `fileId`）：

| 数据形态 | 处理 |
|---|---|
| `recentTurns[].userUploadedImages[].fileId == null`（旧记录） | manifest 跳过该项；URL 仍走 `imageUrls` 视觉 part；不影响对话 |
| `imageUrls` 字段残留（v4 之前的 schema） | `@JsonIgnoreProperties(ignoreUnknown=true)` 静默丢弃 |

---

## 8. 与现有方案的关系

| 文档 | 关系 |
|---|---|
| `上下文记忆持久化方案.md` v5 | 本方案是其"轮次绑定图片"语义的**自然延伸**：从 url 字段下沉到 fileId 字段。`TurnImage.fileId` 在 v5 已预留，本次正式启用。 |
| `Progressive-Disclosure-上下文与文件管理方案.md` | 本方案实现了其"文件 Layer 1: Discovery"层（manifest 列清单，不写 URL）。 |
| `Agent总结阶段文件管理修复方案.md` | 本方案与之正交：那个方案修复"isImageFile 判定"，本方案修复"如何传 fileId"，两者协同。 |

---

## 9. 决策点（待团队评审）

| 决策 | 选项 | 推荐 |
|---|---|---|
| D1：兼容期保留 URL 直传 fallback | ① 保留 1-2 周 / ② 一次性切换 | ① 保留 |
| D2：Agent 产出图是否默认入 `picture` 表 | ① 全部入 / ② 仅最终产出入 / ③ 不入 | ① 全部入（方便用户后续复用） |
| D3：`AgentContext` 是否新增 `userId` 字段 | ① 加 / ② 用 `convSvc.getById` 反查 | ② 反查（改动最小，且本来只在工具产出注册时需要） |
| D4：URL 签名化（临时 URL） | ① 本方案做 / ② 后续单独做 | ② 推后 |
| D5：是否在工具失败时给 LLM "重试提示" | ① 是 / ② 否 | ① 是（"请检查 image_file_ids 是否为 file_xxxxxx 格式"） |

---

## 10. 附录：参数命名一致性总览

### 改造前

| 工具 | 字段名 | 类型 |
|---|---|---|
| seedDream | `image_input` | array |
| gptimage2 | `image_input` | array |
| nanobanana2 | `image_input` | array |
| image_ocr | `imageUrl` | string |

### 改造后

| 工具 | 字段名 | 类型 |
|---|---|---|
| seedDream | `image_file_ids` | array |
| gptimage2 | `image_file_ids` | array |
| nanobanana2 | `image_file_ids` | array |
| image_ocr | `image_file_id` | string |

命名约定（`tool-design` Gotcha 4 要求的一致性）：
- 多图：`image_file_ids`（复数 + `_ids`）
- 单图：`image_file_id`（单数 + `_id`）
- 全部 `snake_case`
- 类型用 `fileId` 而非 `id`，避免与其他类型 ID 混淆

---

## 11. 验收标准

本方案落地完成的判断：

1. ✅ 4 个图像工具的 schema 字段均为 `image_file_id(s)`
2. ✅ LLM 生成的工具调用参数中 ≥ 95% 使用 `file_xxx` 格式（线上观测）
3. ✅ message.content 字符串中不再出现 `https://cos.crispix.fun/` 字面量
4. ✅ Agent 产出图 100% 注册到 `picture` 表（有 fileId）
5. ✅ 多轮对话场景下，对比改造前 message history token 总数减少 ≥ 30%
6. ✅ 多模态视觉 part 仍正常工作（`Message.imageUrls` 不变）
7. ✅ 兼容期日志中"建议使用 image_file_ids"告警率 ≤ 5%

---

## 12. 后续演进方向

- **临时签名 URL**：fileId → URL 解析改为返回带 expires 的签名 URL，提升安全性
- **跨 conversation 文件复用**：允许用户在不同 conversation 中引用同一个 fileId
- **批量获取/上传工具**：`upload_files_from_urls(urls) → fileIds`，简化外链图引入
- **fileId 软删除可见性**：被删除的图在 manifest 标记为 `[已删除]`，避免 LLM 调用失败

---

**END**
