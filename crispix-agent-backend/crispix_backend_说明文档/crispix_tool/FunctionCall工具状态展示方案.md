# Function Call 工具状态展示方案

> v2.3 / 2026-06-04  
> 目标：为智能体 Function Call 增加可感知生命周期，前端可展示 **running → success / failed** 状态，并明确工具产物类型（image / skill / file 等）。
>
> **v2.3 相对 v2.2 的主要变更：**
> - 强化前端两事件协同机制说明：`tool_status(success)` 与产物事件职责分工、两阶段渲染时序、防御性建议
> - §7.2 代码注释明确两阶段渲染（①关闭 loading ②填充产物）
> - §7.3 UI 组件建议补充 `success（无产物）` 过渡态
> - 新增 §7.5 两事件协同设计说明
>
> **v2.2 相对 v2.1 的主要变更：**
> - 修正事件顺序：`tool_status(success)` 先于产物事件推送，避免前端 loading 动画闪烁
> - `toolType` 改由 `BaseTool.getToolType()` 接口方法自声明，取代外部 `ToolTypeRegistry` 维护表，消除漏注册风险
> - `ToolOutput` 新增结构化 `failed` / `failReason` 字段，取代字符串启发式判断，提升失败判定的可靠性

---

## 一、现状与问题

### 1.1 当前工具执行链路

```
用户请求 POST /AutoAgent
    │
    ▼
GenieController ──► SSEPrinter(SseEmitter) + AgentContext
    │
    ▼
ReactHandlerImpl / PlanSolveHandlerImpl
    │
    ▼
ReactImplAgent.run()  [ReAct 循环: think → act, 最多 maxSteps 轮]
    │
    ├─ think()
    │     LLM.askTool() ──► 决策 toolCalls
    │     printer.send("tool_thought", ...)     ← LLM 思考过程（流式/非流式）
    │
    └─ act()
          executeToolsRaw(toolCalls)              ← 并发执行，阻塞等待全部完成
                │
                ▼
          每个工具完成后 printer.send(eventType, ToolResult)
                eventType = image | file | image_ocr | skill | tool_result ...
                isFinal = true                    ← 触发 persistFinal 入库
```

**核心痛点：**

| 问题 | 影响 |
|------|------|
| `executeToolsRaw` 阻塞等待 | 工具开始执行到完成之间，前端无任何 SSE 事件 |
| 图像生成类工具耗时 10–60s | 用户看到「假死」，无法区分是在思考还是在调工具 |
| 多工具并发 | 无法知道哪个工具正在跑、哪个已完成 |
| 产物事件无 `callId` | 前端只能靠 `toolName` 模糊匹配，并发同类型工具时易错位 |
| 失败判定不统一 | `executeToolRaw` 吞异常后返回 `"Tool xxx Error."` 字符串，前端难以结构化展示 |

### 1.2 当前 SSE 事件体系

| messageType | 触发位置 | isFinal | 是否入库 | 携带数据 |
|-------------|---------|---------|---------|---------|
| `tool_thought` | `ReactImplAgent.think()` | true | 是 → message_tool_thought | LLM 决策思考文本 |
| `image` / `file` / `image_ocr` / `prompt_opt_tool` / `skill` | `ReactImplAgent.act()` | true | 是 → message_tool | ToolOutput.payload |
| `tool_result` | `ReactImplAgent.act()` | true | 是 → message_tool | 普通工具文本结果 |
| `context_usage` | `BaseAgent.reportContextWindow()` | false | 节流落库 | 上下文窗口分层 |
| `result` | `ReactHandlerImpl` 收尾 | true | 是 → message_result | taskSummary + fileList |
| **`tool_status`（新增）** | `ReactImplAgent.act()` | false | 否 | status + **toolType** + displayName |

**缺失（本方案补齐）：** 工具执行过程中的中间态事件，且 running 时需明确工具产物类型（image / skill 等）。

## 二、系统架构分析

### 2.1 分层架构

```mermaid
flowchart TB
    subgraph Frontend["前端"]
        UI[工具状态卡片 / 产物预览]
        SSEClient[SSE 事件监听]
    end

    subgraph Controller["接入层"]
        GC[GenieController /AutoAgent]
        MA[MultiAgentServiceImpl 代理层]
    end

    subgraph Handler["调度层"]
        RHI[ReactHandlerImpl]
        PSH[PlanSolveHandlerImpl]
    end

    subgraph Agent["Agent 层"]
        RIA[ReactImplAgent]
        BA[BaseAgent.executeToolsRaw]
        TC[ToolCollection.execute]
    end

    subgraph Tool["工具层"]
        IT[ImageTools / OCR / Skill / File ...]
        TO[ToolOutput 协议]
    end

    subgraph Output["输出层"]
        SP[SSEPrinter]
        AR[AgentResponse]
        MPS[MessagePersistenceServiceImpl]
    end

    UI --> SSEClient
    SSEClient --> GC
    SSEClient --> MA
    GC --> RHI
    GC --> PSH
    MA --> GC
    RHI --> RIA
    RIA --> BA --> TC --> IT
    IT --> TO
    RIA --> SP --> AR
    SP --> SSEClient
    AR --> MPS
```

### 2.2 关键类职责

| 类 | 职责 | 与工具状态的关系 |
|----|------|----------------|
| `ToolCall` | LLM 返回的 function call（含 `id`, `function.name`, `function.arguments`） | **`callId` 的唯一来源** |
| `ToolOutput` | 工具统一返回协议（llmResult + sseEventType + ssePayload） | 产物数据，不含状态 |
| `ReactImplAgent.act()` | 工具执行 + SSE 派发 | **状态通知注入点（推荐）** |
| `BaseAgent.executeToolsRaw()` | 并发调用 `ToolCollection.execute()` | 不改接口，仅在上层发状态 |
| `SSEPrinter` | 序列化 `AgentResponse` 并推送 SSE | 需新增 `tool_status` case |
| `MessagePersistenceServiceImpl` | `isFinal=true` 时分流入库 | `tool_status` 不入库 |
| `AgentResponse.ToolResult` | 工具产物载体 | 建议补充 `callId` 字段 |

### 2.3 两条 SSE 通路

1. **直连通路**（`/AutoAgent`）：`SSEPrinter` → `AgentResponse` JSON 直接推给前端。
2. **代理通路**（`MultiAgentServiceImpl` → HTTP 转发）：经 `ReactAgentResponseHandler.buildIncrResult` 包装为 `GptProcessResult`。

`tool_status` 在代理通路会走 `BaseAgentResponseHandler` 的 `default` 分支，整包 `AgentResponse` 序列化进 `eventData.resultMap`，前端解析方式与直连一致，**无需额外改造 Handler**。

### 2.4 ReAct 单轮时序（现状 vs 目标）

**现状：**

```
tool_thought ──────────────────────────► (长时间空白) ──► image ──► (下一轮 think)
```

**目标：**

```
tool_thought ──► tool_status(running) ──► ...执行中... ──► tool_status(success) ──► image
                     ↑ 毫秒级 + toolType              ↑ 先关闭 loading              ↑ 再展示产物
```

> 关键顺序：**success 先于产物**。前端先收到 success 关闭 loading 动画，再收到 `image` 渲染图片，逻辑清晰、无闪烁。

---

## 三、设计目标

| 目标 | 说明 |
|------|------|
| 即时反馈 | LLM 选中工具后，**毫秒级**推送 running 状态 |
| 明确工具类型 | `tool_status` 携带 `toolType`，前端据此选择 UI（图像骨架屏 / Skill 面板 / 通用工具条等） |
| 完整生命周期 | `running → success / failed` 三态，无额外子类型 |
| 精准关联 | 用 `callId`（= `ToolCall.id`）关联状态事件与产物事件 |
| 工具自声明类型 | `BaseTool` 新增 `getToolType()` default 方法，工具各自声明产物类型，无需外部维护注册表 |
| 不入库 | 中间态为临时事件，`isFinal=false`，不增加 DB 负担 |
| 历史回放兼容 | 历史消息只存最终产物；回放时直接展示 success 态（无 running 动画） |

---

## 四、状态模型

### 4.1 三态枚举

`tool_status` 事件只表达执行状态，**不设 running 子类型**，统一为 `running`：

| 状态值 | 含义 | 前端展示 | 触发时机 |
|--------|------|---------|---------|
| `running` | 执行中（过程态） | 🔄 执行中 + 按 `toolType` 选 UI 骨架 | `executeToolsRaw` 调用前 |
| `success` | 成功（终态） | ✅ 已完成 + 产物 | 工具返回且判定非失败 |
| `failed` | 失败（终态） | ❌ 失败 + 错误信息 | 工具异常或结果判定失败 |

> 说明：不单独设 `pending` 态。LLM 决策阶段已由 `tool_thought` 覆盖；工具被选中后立即进入 `running`。

### 4.2 工具类型 `toolType`（关键字段）

`tool_status` 与产物 SSE 是**两条独立事件**，职责分离：

| 字段 / 事件 | 职责 | 示例 |
|------------|------|------|
| `messageType = "tool_status"` | 表达**执行状态**（running / success / failed） | 状态卡片、loading 动画 |
| `resultMap.toolType` | 表达**工具产物类型**，与产物 SSE 的 `messageType` 对齐 | `image` / `skill` / `file` ... |
| `messageType = "image"` 等 | 工具**执行完成后**推送产物数据 | 图片 URL、Skill 内容等 |

前端在收到 `tool_status(running)` 时，通过 `toolType` 即可知道「这是图像工具还是 Skill 工具」，从而渲染对应骨架屏；无需等到产物事件到达。

**`toolType` 取值**（与现有 `ToolEventType` 枚举一致）：

| toolType 值 | 含义 | 对应产物 SSE messageType |
|-------------|------|--------------------------|
| `image` | 图像生成 / 编辑类工具 | `image` |
| `file` | 文件读写类工具 | `file` |
| `image_ocr` | 图像理解 / OCR 类工具 | `image_ocr` |
| `prompt_opt_tool` | 提示词优化类工具 | `prompt_opt_tool` |
| `skill` | Skill 读取类工具 | `skill` |
| `tool_result` | 无特殊产物的通用工具（兜底） | `tool_result` |

**解析来源**：`toolType` 和 `displayName` 由工具类自身通过 `BaseTool` 接口方法声明，`ReactImplAgent` 执行前直接从 `ToolCollection` 取工具实例读取，**不依赖外部注册表**。

优势：新增工具只需在工具类覆盖接口方法，不会因为忘记注册表同步而产生 fallback 兜底错误。

**`BaseTool` 接口新增两个 default 方法：**

```java
public interface BaseTool {
    // ... 现有 getName() / getDescription() / toParams() / execute() ...

    /**
     * 工具产物类型，与 ToolEventType 枚举值对齐。
     * 用于 tool_status.toolType 字段，前端据此选择 UI 骨架。
     * 默认为 "tool_result"（通用文本结果）。
     */
    default String getToolType() {
        return "tool_result";
    }

    /**
     * 用户友好显示名称，用于 tool_status.displayName。
     * 默认返回工具名称本身。
     */
    default String getDisplayName() {
        return getName();
    }
}
```

**各工具覆盖示例：**

| 工具类 | getToolType() | getDisplayName() |
|--------|--------------|-----------------|
| `NanoBanana2Tool` | `"image"` | `"图像生成"` |
| `GptImage2Tool` | `"image"` | `"图像生成 (GPT)"` |
| `SeedDreamTool` | `"image"` | `"图像编辑"` |
| `ImageOcrTool` | `"image_ocr"` | `"图像理解"` |
| `SkillReadTool` | `"skill"` | `"Skill 加载"` |
| `PromptOptTool` | `"prompt_opt_tool"` | `"提示词优化"` |
| `FileTool` | `"file"` | `"文件处理"` |
| *(未覆盖)* | `"tool_result"` (default) | `getName()` (default) |

> 新增工具只需在工具类中覆盖这两个方法；不覆盖则自动 fallback 为 `tool_result` 类型。

### 4.3 核心数据结构

#### `ToolStatus` 枚举（新增）

```java
// com.jd.genie.agent.enums.ToolStatus
public enum ToolStatus {
    RUNNING("running"),
    SUCCESS("success"),
    FAILED("failed");
    // @JsonValue getValue()
}
```

#### `ToolStatusEvent` DTO（新增）

```java
// com.jd.genie.agent.dto.tool.ToolStatusEvent
@Data @Builder
public class ToolStatusEvent {
    /** 与 ToolCall.id 一致，前端关联键 */
    private String callId;
    /** LLM function name，如 "nanobanana2_image_generation_tool" */
    private String toolName;
    /**
     * 工具产物类型，与 ToolEventType / 产物 SSE messageType 对齐。
     * 取值：image | file | image_ocr | prompt_opt_tool | skill | tool_result
     */
    private String toolType;
    /** 用户友好名称，如「图像生成」 */
    private String displayName;
    /** 执行状态：running | success | failed */
    private ToolStatus status;
    /** 可选状态描述文案 */
    private String message;
    /** running 时携带的入参摘要（已裁剪） */
    private Map<String, Object> paramSummary;
    /** failed 时携带 */
    private String errorMessage;
    private long timestamp;
}
```

#### `ToolOutput` 新增失败字段（修改现有类）

```java
@Data @Builder
public class ToolOutput {
    private String llmResult;       // 现有
    private ToolEventType sseEventType;  // 现有
    private Object ssePayload;      // 现有
    private String digitalEmployee; // 现有

    /**
     * 新增：工具是否执行失败。
     * 工具层显式设置，优先于后续字符串匹配判断。
     * 成功时无需设置（默认 false）。
     */
    private boolean failed;

    /**
     * 新增：失败原因，配合 failed=true 使用。
     * 直接透传至 tool_status 的 errorMessage 字段展示给前端。
     */
    private String failReason;
}
```

> 工具层通过 `ToolOutput.builder().failed(true).failReason("上游 API 超时").llmResult("图像生成失败").build()` 表达失败，Agent 层无需再做字符串猜测。

#### `AgentResponse.ToolResult` 补充（建议）

```java
public static class ToolResult {
    // ... 现有字段 ...
    /** 新增：与 tool_status.callId 对齐，便于产物事件直接更新状态卡片 */
    private String callId;
}
```

#### `ToolEventType` 补充

```java
TOOL_STATUS("tool_status");
```

---

## 五、后端实现方案

### 5.1 改动点总览

| 步骤 | 文件 | 改动 |
|------|------|------|
| 1 | `ToolStatus.java` | 新增枚举（running / success / failed） |
| 2 | `ToolStatusEvent.java` | 新增 DTO（含 toolType / displayName） |
| 3 | `BaseTool.java` | 新增 `getToolType()` / `getDisplayName()` default 方法 |
| 4 | 各工具类（Image/OCR/Skill/File 等） | 覆盖 `getToolType()` / `getDisplayName()` |
| 5 | `ToolOutput.java` | 新增 `failed` / `failReason` 字段 |
| 6 | `ToolParamSummarizer.java` | 新增入参裁剪工具类 |
| 7 | `ToolEventType.java` | 追加 `TOOL_STATUS("tool_status")` |
| 8 | `AgentResponse.ToolResult` | 追加 `callId` |
| 9 | `ReactImplAgent.act()` | 注入状态通知 + 调整发送顺序（success 先于产物）+ ToolResult 填 callId |
| 10 | `SSEPrinter` | 新增 `tool_status` case |
| 11 | `ExecutorAgent.act()` | 同步改造（Plan 模式兼容） |

### 5.2 `ReactImplAgent.act()` 改造

```java
@Override
public String act() {
    if (toolCalls.isEmpty()) {
        setState(AgentState.FINISHED);
        return getMemory().getLastMessage().getContent();
    }

    // ① 执行前：逐个推送 running
    for (ToolCall command : toolCalls) {
        sendToolStatus(command, ToolStatus.RUNNING, null);
    }

    // ② 并发执行（现有逻辑不变）
    Map<String, Object> toolResults = executeToolsRaw(toolCalls);

    // ③ 逐个处理结果
    List<String> results = new ArrayList<>();
    for (ToolCall command : toolCalls) {
        Object raw = toolResults.get(command.getId());
        String toolName = command.getFunction().getName();
        Map<String, Object> toolParam = JSON.parseObject(command.getFunction().getArguments(), Map.class);
        ToolExecutionOutcome outcome = evaluateOutcome(raw);

        // ③-a 先发终态状态 SSE（关闭 loading 动画）
        sendToolStatus(command,
            outcome.isFailed() ? ToolStatus.FAILED : ToolStatus.SUCCESS,
            outcome.getErrorMessage());

        // ③-b 再发产物 SSE（展示内容，前端此时 loading 已关闭）
        if (!outcome.isFailed()) {
            dispatchToolResult(command, raw, toolName, toolParam, outcome);
        }

        // ③-c 写入 LLM 记忆（现有逻辑）
        // ...
    }
    return String.join("\n\n", results);
}
```

**辅助方法：**

```java
private void sendToolStatus(ToolCall command, ToolStatus status, String errorMessage) {
    String toolName = command.getFunction().getName();

    // 直接从 ToolCollection 取工具实例读取类型与名称，无需外部注册表
    BaseTool tool = availableTools.getTool(toolName);
    String toolType    = tool != null ? tool.getToolType()    : "tool_result";
    String displayName = tool != null ? tool.getDisplayName() : toolName;

    ToolStatusEvent.Builder b = ToolStatusEvent.builder()
        .callId(command.getId())
        .toolName(toolName)
        .toolType(toolType)
        .displayName(displayName)
        .status(status)
        .timestamp(System.currentTimeMillis());

    if (status == ToolStatus.RUNNING) {
        b.message(displayName + " 执行中...")
          .paramSummary(ToolParamSummarizer.summarize(command.getFunction().getArguments()));
    } else if (status == ToolStatus.SUCCESS) {
        b.message(displayName + " 完成");
    } else {
        b.message(displayName + " 失败")
          .errorMessage(errorMessage);
    }

    printer.send(null, "tool_status", b.build(), null, false);
}
```

### 5.3 失败判定规则

判定优先级：**结构化标志 → 异常兜底字符串**，不再依赖中文关键词匹配。

```java
private ToolExecutionOutcome evaluateOutcome(Object raw) {
    // Level 1：工具返回 null（executeToolRaw 吞异常后兜底）
    if (raw == null) {
        return ToolExecutionOutcome.failed("工具返回 null");
    }

    // Level 2：ToolOutput 协议 —— 优先读取结构化 failed 字段
    if (raw instanceof ToolOutput out) {
        if (out.isFailed()) {
            String reason = StringUtils.isNotBlank(out.getFailReason())
                ? out.getFailReason() : "工具执行失败";
            return ToolExecutionOutcome.failed(reason);
        }
        // 防御性检查：sseEventType 非空但 payload 为空，说明工具内部异常但未设置 failed 标志
        if (out.getSseEventType() != null && out.getSsePayload() == null) {
            return ToolExecutionOutcome.failed(
                StringUtils.isNotBlank(out.getLlmResult()) ? out.getLlmResult() : "工具产物为空");
        }
        return ToolExecutionOutcome.success();
    }

    // Level 3：普通 String 返回 —— 仅处理 BaseAgent.executeToolRaw 的固定异常格式（兜底）
    String text = raw.toString();
    if (text.startsWith("Tool ") && text.endsWith(" Error.")) {
        return ToolExecutionOutcome.failed(text);
    }
    if (text.startsWith("Error:")) {
        return ToolExecutionOutcome.failed(text);
    }
    return ToolExecutionOutcome.success();
}
```

**判定逻辑说明：**

| 层级 | 触发条件 | 说明 |
|------|---------|------|
| Level 1 | `raw == null` | `executeToolRaw` 捕获异常后的极端兜底 |
| Level 2a | `ToolOutput.failed = true` | **主路径**：工具层主动声明失败，最可靠 |
| Level 2b | `sseEventType != null && ssePayload == null` | 工具有产物类型却未填 payload，防御性兜底 |
| Level 3 | `text` 以固定前缀/后缀匹配 | 仅处理 `BaseAgent.executeToolRaw` 的遗留格式 |

> 工具层迁移方式：将原来 `return ToolOutput.builder().llmResult("生成失败，原因：...").build()` 改为  
> `return ToolOutput.builder().failed(true).failReason("上游 API 超时").llmResult("图像生成失败").build()`  
> 两者向后兼容，可逐工具渐进迁移。

### 5.4 `SSEPrinter` 改动

```java
case "tool_status": {
    if (message instanceof ToolStatusEvent evt) {
        Map<String, Object> map = JSON.parseObject(JSON.toJSONString(evt), Map.class);
        map.put("agentType", agentType);
        response.setResultMap(map);
    }
    break;
}
```

### 5.5 持久化策略

- `tool_status` 统一 `isFinal = false` → `persistFinal` **不会被调用**。
- 产物事件（`image` / `tool_result` 等）保持 `isFinal = true`，正常入库。
- **历史回放**：从 `message_tool` 加载的消息天然是终态产物，前端渲染时默认 `status = success`，无需 running 动画。

### 5.6 `toolType` 解析逻辑

`toolType` 直接从 `ToolCollection` 取工具实例读取，无额外解析步骤：

```java
BaseTool tool = availableTools.getTool(toolName);
String toolType    = tool != null ? tool.getToolType()    : "tool_result";
String displayName = tool != null ? tool.getDisplayName() : toolName;
```

`tool.getToolType()` 返回值与 `ToolEventType.getValue()` 对齐（见 §4.2），保证 `tool_status.toolType` 与后续产物 SSE 的 `messageType` 一一对应。

> `availableTools` 是 `ReactImplAgent` 已有成员变量，此处仅调用现有方法，无额外依赖。

### 5.7 `paramSummary` 裁剪规则

| 参数类型 | 处理 |
|---------|------|
| 字符串 > 100 字符 | 截断 + `"..."` |
| `data:` 开头 (Base64) | 替换为 `"[base64图片]"` |
| `http` 开头 URL | 保留 |
| 数组 | `"[N 项]"` |
| 嵌套 Map | 递归裁剪，深度 ≤ 2 |

---

## 六、SSE 协议（前端契约）

### 6.1 SSE 事件职责对照

| SSE messageType | 何时推送 | 前端用途 |
|-----------------|---------|---------|
| `tool_status` | 工具开始 / 结束 | 状态卡片：`status` + `toolType` 决定 UI |
| `image` / `skill` / `file` / ... | 工具执行完成 | 渲染产物内容 |
| `tool_result` | 通用工具完成 | 渲染文本结果 |

### 6.2 `tool_status` 事件示例

**running（图像工具）：**

```json
{
  "requestId": "req_xxx",
  "messageId": "msg_yyy",
  "messageType": "tool_status",
  "isFinal": false,
  "messageTime": "1748880000000",
  "resultMap": {
    "callId": "call_abc123",
    "toolName": "nanobanana2_image_generation_tool",
    "toolType": "image",
    "displayName": "图像生成",
    "status": "running",
    "message": "图像生成 执行中...",
    "paramSummary": { "prompt": "一只橘猫坐在屋顶..." },
    "timestamp": 1748880000000,
    "agentType": 1
  }
}
```

**running（Skill 工具）：**

```json
{
  "messageType": "tool_status",
  "isFinal": false,
  "resultMap": {
    "callId": "call_def456",
    "toolName": "skill_read_tool",
    "toolType": "skill",
    "displayName": "Skill 加载",
    "status": "running",
    "message": "Skill 加载 执行中...",
    "paramSummary": { "skillName": "frontend-design" },
    "timestamp": 1748880001000
  }
}
```

**success：**

```json
{
  "messageType": "tool_status",
  "isFinal": false,
  "resultMap": {
    "callId": "call_abc123",
    "toolName": "nanobanana2_image_generation_tool",
    "toolType": "image",
    "displayName": "图像生成",
    "status": "success",
    "message": "图像生成 完成",
    "timestamp": 1748880030000
  }
}
```

**failed：**

```json
{
  "messageType": "tool_status",
  "isFinal": false,
  "resultMap": {
    "callId": "call_abc123",
    "toolName": "nanobanana2_image_generation_tool",
    "toolType": "image",
    "displayName": "图像生成",
    "status": "failed",
    "message": "图像生成 失败",
    "errorMessage": "上游 API 超时",
    "timestamp": 1748880020000
  }
}
```

### 6.3 产物事件补充 callId

```json
{
  "messageType": "image",
  "isFinal": true,
  "toolResult": {
    "callId": "call_abc123",
    "toolName": "nanobanana2_image_generation_tool",
    "toolParam": { "prompt": "..." },
    "subType": "image",
    "payload": { "url": "https://...", "name": "output.png" }
  },
  "resultMap": { "url": "https://...", "name": "output.png" }
}
```

### 6.4 完整事件时序

> **核心规则：同一工具的 `tool_status(success/failed)` 必须先于产物事件（`image`/`skill` 等）推送。**  
> 前端先收到 success 关闭 loading，再收到产物渲染内容，逻辑无歧义。

**单工具（图像）：**

```
tool_thought          LLM 思考（可选，流式）
tool_status           status=running, toolType=image      ← 前端渲染图像骨架屏
  ... 10-30s ...
tool_status           status=success, toolType=image      ← 先关闭 loading
image                 产物数据（isFinal=true, callId）    ← 再渲染图片
```

**单工具（Skill）：**

```
tool_status           status=running, toolType=skill      ← 前端渲染 Skill 加载面板
tool_status           status=success, toolType=skill      ← 先关闭 loading
skill                 产物数据（skillName, content...）   ← 再展示 Skill 内容
```

**单工具（失败）：**

```
tool_status           status=running, toolType=image
tool_status           status=failed,  errorMessage="上游 API 超时"
（无产物事件）
```

**多工具并发：**

```
tool_status  callId=c1  running   toolType=image
tool_status  callId=c2  running   toolType=image_ocr
                        ↓ OCR 先完成
tool_status  callId=c2  success   toolType=image_ocr
image_ocr    callId=c2  payload=...
                        ↓ 图像后完成
tool_status  callId=c1  success   toolType=image
image        callId=c1  payload=...
```

---

## 七、前端实现指南

### 7.1 状态表

```typescript
type ToolCallStatus = 'running' | 'success' | 'failed'
/** 与产物 SSE messageType / ToolEventType 对齐 */
type ToolType = 'image' | 'file' | 'image_ocr' | 'prompt_opt_tool' | 'skill' | 'tool_result'

interface ToolCallState {
  callId: string
  toolName: string
  toolType: ToolType        // 决定 UI 骨架类型
  displayName: string
  status: ToolCallStatus
  message: string
  errorMessage?: string
  startTime: number
  endTime?: number
  paramSummary?: Record<string, unknown>
  payload?: unknown          // 由 image/file/skill 等产物事件填入
}
```

维护 `Map<string, ToolCallState>`，key = `callId`。

### 7.2 事件处理

> **两阶段渲染原则：**  
> - **阶段一**（`tool_status success` 到达）：关闭 loading 动画，卡片切换到「已完成」态，但产物区域暂留占位符。  
> - **阶段二**（产物事件到达）：payload 填入已有 success 卡片，渲染产物内容。  
> 两条事件后端紧挨发送，前端几乎同时收到，但保持两阶段语义可应对网络抖动与未来异步扩展。

```typescript
function handleAgentSSE(event: AgentResponse) {
  switch (event.messageType) {

    // ─── 工具状态事件：驱动状态机 ───────────────────────────────────────
    case 'tool_status': {
      const m = event.resultMap
      const existing = toolCallMap.get(m.callId)

      if (m.status === 'running') {
        // 工具刚被 LLM 选中，立即创建骨架卡片（loading 态）
        toolCallMap.set(m.callId, {
          callId: m.callId,
          toolName: m.toolName,
          toolType: m.toolType,        // image | skill | file | ...
          displayName: m.displayName,
          status: 'running',
          message: m.message,
          paramSummary: m.paramSummary,
          startTime: m.timestamp ?? Date.now(),
          payload: undefined,          // 产物尚未到达
        })
        renderToolCard(m.callId)       // 按 toolType 渲染骨架屏（见 §7.3）

      } else if (m.status === 'success' && existing) {
        // ─── 阶段一：关闭 loading，卡片进入「已完成」态 ───
        // 此时产物事件尚未到达，payload 仍为 undefined
        // 卡片应显示完成文案，产物区域展示加载占位符（而非空白或错误）
        existing.status = 'success'
        existing.message = m.message
        existing.endTime = m.timestamp ?? Date.now()
        updateToolCard(m.callId)       // loading 动画关闭，显示「✅ 完成」文案

      } else if (m.status === 'failed' && existing) {
        // 失败终态：无产物事件跟随，直接展示错误
        existing.status = 'failed'
        existing.message = m.message
        existing.errorMessage = m.errorMessage
        existing.endTime = m.timestamp ?? Date.now()
        updateToolCard(m.callId)       // 卡片变红，展示 errorMessage
      }
      break
    }

    // ─── 产物事件：填充内容 ─────────────────────────────────────────────
    case 'image':
    case 'file':
    case 'image_ocr':
    case 'prompt_opt_tool':
    case 'skill':
    case 'tool_result': {
      const callId = event.toolResult?.callId

      if (callId && toolCallMap.has(callId)) {
        // ─── 阶段二：产物到达，填入已有 success 卡片 ───
        // tool_status(success) 已先到达，卡片已处于 success 态（loading 已关闭）
        // 此时仅需把 payload 挂载到状态对象，触发卡片内产物区域渲染
        const state = toolCallMap.get(callId)!
        state.payload = event.resultMap ?? event.toolResult
        updateToolCard(callId)         // 产物区域从占位符切换为真实内容
      }

      // 保留现有产物渲染逻辑（在消息流中插入产物卡片/图片）
      renderProduct(event)
      break
    }
  }
}
```

**防御性处理：**

```typescript
// 产物事件先于 tool_status(running) 到达（极端情况 / 历史数据重放）
// → callId 不在 Map 中，跳过状态绑定，直接走 renderProduct 兜底渲染
if (callId && !toolCallMap.has(callId)) {
  renderProduct(event)   // 降级为无状态卡片直接展示产物
  return
}

// tool_status(success) 到达时 existing.payload 已存在（极罕见，后端重发场景）
// → 直接忽略 success 态的覆盖逻辑，不清空 payload
if (m.status === 'success' && existing?.payload !== undefined) {
  existing.status = 'success'
  existing.endTime = m.timestamp ?? Date.now()
  // payload 已有，无需等待第二阶段，直接触发完整渲染
  updateToolCard(m.callId)
}
```

### 7.3 UI 组件建议

**按 `toolType` 选择 UI 骨架，并区分三个渲染阶段：**

| toolType | running 态 | success（无产物）过渡态 | success（有产物）完成态 |
|----------|-----------|----------------------|----------------------|
| `image` | 图片占位框 + 脉冲动画 | ✅ 完成文案 + 灰色图片占位符 | 图片预览卡片 |
| `skill` | Skill 名称 + 加载 spinner | ✅ 完成文案 + 内容加载占位 | Skill 内容面板 |
| `image_ocr` | 文本区域 skeleton | ✅ 完成文案 + 文本占位 | OCR 识别结果 |
| `file` | 文件图标 + 加载 spinner | ✅ 完成文案 + 文件占位 | 文件列表 / 下载链接 |
| `prompt_opt_tool` | 文本 diff 区域 skeleton | ✅ 完成文案 + diff 占位 | 优化后提示词 |
| `tool_result` | 通用工具条 + spinner | ✅ 完成文案 | 文本结果 |

> **过渡态说明：** `tool_status(success)` 到达 → 产物事件到达，这段时间通常 < 5ms（后端紧挨发送），但网络抖动时可能达数百毫秒。  
> 过渡态的产物占位符避免了从 loading 直接跳到空白的视觉抖动。

**行内状态卡片示例（toolType=image）：**

```
┌─────────────────────────────────────────┐
│ 🔄 图像生成 执行中...                    │
│    toolType: image · 已用时 12s          │
│    prompt: 一只橘猫坐在屋顶...           │
│    [图片占位框]                          │
└─────────────────────────────────────────┘
```

**多工具并发列表：**

```
正在执行 2 个工具：
  ✅ 图像理解 (image_ocr)   完成
  🔄 图像生成 (image)       running · 23s
```

### 7.4 历史消息回放

从 DB 加载的 `message_tool` 记录无 `tool_status` 中间态：

```typescript
function hydrateFromHistory(msg: MessageTool) {
  return {
    callId: msg.messageId,   // 历史无 callId，用 messageId 兜底
    toolName: msg.toolName,
    status: 'success' as const,
    payload: JSON.parse(msg.resultMap),
    // 不展示 running 动画，直接渲染产物
  }
}
```

### 7.5 两事件协同设计说明

`tool_status(success)` 与产物事件（`image`/`skill` 等）保持**两条独立事件**，而非合并为一条，是出于以下设计考量：

| 关注点 | `tool_status(success)` | 产物事件（`image`/`skill`/...） |
|--------|----------------------|-------------------------------|
| 职责 | 状态机驱动（关闭 loading） | 内容渲染（填充产物） |
| `isFinal` | `false` → **不入库** | `true` → **入库，供历史回放** |
| 携带数据 | 状态元信息（轻量） | 产物 payload（可能较大） |
| 前端动作 | 更新卡片状态，loading 动画关闭 | 填充内容，渲染产物 |
| 与历史回放关系 | 仅实时存在，历史不重放 | 历史回放时直接渲染为产物卡片 |

**两阶段渲染时序（前端视角）：**

```
tool_status(success) 到达             产物事件到达（通常几毫秒后）
        ↓                                        ↓
卡片：running → success               payload 填入 → 渲染产物
loading 关闭 ✅                       产物展示 ✅
产物区域：脉冲占位符 → 灰色占位符     → 真实内容
```

**为什么不把产物内嵌到 `tool_status(success)` 里？**

1. **持久化冲突**：`tool_status` 是 `isFinal=false` 的临时事件，设计上不入库。产物数据如果内嵌进来，要么随 success 事件丢失，要么破坏持久化门控策略。
2. **职责混用**：状态事件 + 产物数据混合后，`SSEPrinter` 的 switch case 需要知道不同 `toolType` 的 payload 结构，打破了现有 image/skill/file 产物事件体系。
3. **可扩展性**：未来产物事件可独立演进（如支持流式产物分片、产物重传），状态事件与之解耦更易扩展。

**防御性建议（网络抖动场景）：**

- 若 `tool_status(success)` 到达，产物迟迟未到（>3s）：卡片保持 success 态，产物区域显示「内容加载中...」，**不回退到 running 态**。
- 若产物事件先于 `tool_status(running)` 到达（极端乱序）：跳过状态绑定，直接降级渲染产物，不报错。
- 若 `tool_status(failed)` 到达后出现同 `callId` 的产物事件（后端异常）：忽略产物，保持 failed 态展示。

---

## 八、扩展方向（可选，非 MVP）

| 方向 | 说明 | 复杂度 |
|------|------|--------|
| 工具内进度回调 | 长耗时工具通过 `AgentContext.printer` 推送 `progress` 子事件（如 30%/60%） | 中 |
| 异步轮询型工具 | 对接 AI 工具箱 `GET /tool/status/{taskId}`，Agent 层轮询并推送 intermediate status | 高 |
| `callId` 入库 | `message_tool` 增加 `call_id` 列，便于调试与全链路追踪 | 低 |
| Plan 模式统一 | `ExecutorAgent` / `PlanningAgent` 同步注入 tool_status | 低 |

---

## 九、实施计划

| 阶段 | 内容 | 预估工时 |
|------|------|---------|
| P0 后端 | `ToolStatus` + `ToolStatusEvent` + `BaseTool.getToolType/getDisplayName` + 各工具类覆盖 | 0.5d |
| P0 后端 | `ToolOutput.failed/failReason` + `ReactImplAgent.act()` 改造（顺序 + status + callId）+ `SSEPrinter` | 0.5d |
| P0 后端 | `ToolResult.callId` + `ExecutorAgent.act()` 同步 + `ToolParamSummarizer` | 0.5d |
| P1 前端 | SSE 监听 + 状态 Map + 按 `toolType` 分派 UI 骨架 | 1d |
| P1 前端 | 多工具并发列表 + running 动画 + 失败态展示 | 0.5d |
| P2 | 联调 + 图像/OCR/Skill/失败 场景验收 | 0.5d |

**验收标准：**

1. 图像生成工具：点击发送后 **1s 内** 出现 `toolType=image, status=running` 骨架卡片。
2. 完成时：先收到 `success`（卡片变绿/完成态），再收到 `image` 产物渲染图片，无闪烁。
3. 并发 OCR + 图像生成：两个卡片独立更新，互不干扰。
4. 工具失败（`ToolOutput.failed=true`）：卡片变红，展示 `failReason`，无产物事件。
5. 刷新历史会话：产物正常展示，无 running 态残留。

---

## 十、与现有文档关系

- 本方案为 [工具执行状态通知方案.md](./工具执行状态通知方案.md) 的 **v2 升级版（当前 v2.3）**，补充了系统架构分析、`toolType` 字段（工具自声明）、`callId` 关联、结构化失败判定与前端契约，并进一步补强了前端两事件协同渲染说明。
- 工具产物协议参见 [工具功能与智能体功能整合方案.md](./工具功能与智能体功能整合方案.md) 中的 `ToolOutput` 章节。
- SSE 事件类型完整列表参见 [工具接口API文档.md](./工具接口API文档.md)。

---

## 附录 A：当前代码关键锚点

| 文件 | 行号区间 | 说明 |
|------|---------|------|
| `ReactImplAgent.java` | think():107-171 | LLM 决策 + tool_thought |
| `ReactImplAgent.java` | act():173-230 | **工具执行 + SSE 派发（主要改造点）** |
| `BaseAgent.java` | executeToolsRaw():253-264 | 并发工具执行 |
| `BaseTool.java` | interface 全文 | **新增 getToolType/getDisplayName 的位置** |
| `ToolOutput.java` | 全文 | **新增 failed/failReason 字段的位置** |
| `SSEPrinter.java` | switch(messageType):79-160 | SSE 序列化 |
| `AgentResponse.java` | ToolResult:73-91 | 产物数据结构（新增 callId） |
| `MessagePersistenceServiceImpl.java` | tool 分流:233-252 | 产物入库（无需修改） |
| `GenieController.java` | AutoAgent():130-191 | SSE 入口（无需修改） |

## 附录 B：v2.x 版本变更记录

| 版本 | 日期 | 主要变更 |
|------|------|---------|
| v2.0 | 2026-05-24 | 初版：tool_status 事件 + callId + running/success/failed 三态 |
| v2.1 | 2026-06-03 | 去掉 phase 子类型，统一 running；新增 toolType 字段（ToolTypeRegistry 外部映射表） |
| v2.2 | 2026-06-03 | ① 修正事件顺序（success 先于产物）；② toolType 改由 BaseTool.getToolType() 自声明；③ ToolOutput 新增 failed/failReason 结构化失败字段 |
| v2.3 | 2026-06-04 | ① §7.2 明确两阶段渲染（阶段一：success 关闭 loading；阶段二：产物填充内容）及防御性处理；② §7.3 补充 success 过渡态 UI；③ 新增 §7.5 两事件协同设计说明（职责分工、持久化边界、网络抖动防御） |
