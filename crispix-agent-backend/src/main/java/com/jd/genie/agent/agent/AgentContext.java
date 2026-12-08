package com.jd.genie.agent.agent;

import com.jd.genie.agent.dto.File;
import com.jd.genie.agent.printer.Printer;
import com.jd.genie.agent.skill.SkillSnapshot;
import com.jd.genie.agent.tool.ToolCollection;
import com.jd.genie.model.dto.FileInformation;
import com.jd.genie.model.req.AgentRequest;
import com.jd.genie.agent.memory.pipeline.MemoryPipeline;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

@Data
@Builder
@Slf4j
@NoArgsConstructor
@AllArgsConstructor
public class AgentContext {
    /**
     * 本次 HTTP 请求的追踪 ID（= AgentRequest.requestId）。
     * 仅用于日志、SSE 心跳、监控 trace，不作为任何资源的隔离键。
     */
    String requestId;

    /**
     * 工作区隔离键（= AgentRequest.appId = conversationId）。
     * 沙箱（E2B）、FileTool 文件上传、SkillSnapshotService 缓存均以此字段做 session 隔离。
     * 同一对话内所有请求值相同，确保沙箱可跨请求复用、文件跨请求可访问。
     *
     * <p>注意：不要把此字段当作 MessageSession UUID 使用——
     * 消息轮次粒度的操作（上下文快照落库等）直接从 AgentRequest.sessionId 取值，
     * 不经过 AgentContext。
     */
    String sessionId;

    /**
     * 会话 ID（= AgentRequest.appId），用于上下文窗口用量等监控数据落库。
     * 与 sessionId 等值，保留此字段是为了兼容已有的内存服务调用链。
     */
    String conversationId;
    /**
     * 登录用户 ID（跨会话画像、L3 user_profile 注入用）。
     * 来源：{@code AgentRequest.userId}，由 SSE 入口 {@code GptQueryReq.user} 透传。
     */
    String userId;

    String query;
    String task;
    /**
     * 消息内容
     */
    Printer printer;
    /**
     * 工具列表
     */
    ToolCollection toolCollection;
    String dateInfo;
    List<File> productFiles;
    Boolean isStream;
    String streamMessageType;
    String sopPrompt;
    String basePrompt;
    Integer agentType;
    List<File> taskProductFiles;
    /**
     * 用户上传的附件列表（支持多模态输入）
     */
    List<FileInformation> uploadFiles;

    /**
     * 当前会话的 skills 快照（可为空；由 SkillSnapshotService 按需构建/刷新）
     */
    SkillSnapshot skillSnapshot;

    /**
     * 当工具（如 ask_user_question）向用户发起交互式确认时置为 true，
     * 通知 React / PlanSolve 优雅结束本轮，等待用户点选提交下一轮。
     */
    @Builder.Default
    volatile boolean waitingForUserInput = false;

    /**
     * 本条消息前端选择的 skill key 列表（对应 skill_definition.skill_key）。
     * 空/null 时继承 conversation.initial_skill；非空时以此为准。
     */
    List<String> skillIds;

    /**
     * 当前对话轮次编号（从 1 开始）。
     *
     * <p>由 Handler 在调用 {@code agent.run()} 前计算并注入：
     * 历史已载入的 user 消息数 + 1 = 当前轮次。
     *
     * <p>用途：
     * <ol>
     *   <li>标记 {@code artifact_produced} 事件中的 {@code turn_index}，
     *       使 {@code FILE_REGISTRY} 能显示「第N轮产出」</li>
     *   <li>在 {@code <ATTACHMENTS>} 块中标注用户本轮上传的文件属于第几轮</li>
     * </ol>
     */
    @lombok.Builder.Default
    int turnIndex = 1;

    /**
     * 用户原始 query（不含动态记忆块 prepend）。
     * 用于保存到数据库时的原始消息，避免 {@code <relevant-memories>} 标签污染持久化数据。
     *
     * <p>由 {@code ContextInjector.build()} 在注入时写入，保存消息时使用此字段而非 {@code query}。
     */
    String originalUserQuery;

    /**
     * 动态记忆块（prepend 到 user message 头部）。
     * 包含 {@code <relevant-memories>}（{- [事实] - [偏好] - [指令] - [工具] - [R轮次·动作] 文件}）。
     * 每轮重建，由 {@code ContextInjector.build()} 注入。
     *
     * <p>此字段不持久化，仅用于当前轮次的 LLM 调用。
     */
    String prependBlock;

    /**
     * Memory v5 门面（per-session）：由 Handler 在 Agent 创建前注入。
     */
    MemoryPipeline memoryPipeline;

    /**
     * 本轮 v5 L1–L3 注入到 system prompt 的文本（供 ContextWindowMeter 从 systemBase 中扣除）。
     */
    String memoryInjectionSystemText;

    /**
     * 本轮 v5 L1–L3 注入到 user message 的文本（计入 memory 分量，已在 historyTokens 中）。
     */
    String memoryInjectionUserText;

    /**
     * 统一的工作区隔离键：优先使用 sessionId（= appId），为空时回退 conversationId。
     */
    public String resolveConversationWorkspaceId() {
        return StringUtils.defaultIfBlank(sessionId, conversationId);
    }
}