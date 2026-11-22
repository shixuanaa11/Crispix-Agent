package com.jd.genie.agent.memory.write;

import com.jd.genie.agent.memory.core.CoreMemoryPipeline;
import com.jd.genie.agent.memory.dto.ToolPair;
import com.jd.genie.agent.memory.history.checkpoint.ConversationCheckpointService;
import com.jd.genie.agent.memory.history.checkpoint.ShortTermCheckpointTags;
import com.jd.genie.agent.memory.offload.OffloadManager;
import com.jd.genie.config.GenieConfig;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;

import java.util.List;

/**
 * MemoryWriter 默认实现：工具 offload + core-L0 双写（P6 起 L4 History 已退役）。
 *
 * <p>职责：
 * <ul>
 *   <li>捕获工具结果（ToolPair）并写入 offload</li>
 *   <li>捕获媒体产物（ArtifactCapture）</li>
 *   <li>回合收尾时触发 core-L0 双写（JSONL + SQLite）</li>
 * </ul>
 *
 * @author axuan
 * @since 1.0.0
 */
@Slf4j
public class MemoryWriterImpl implements MemoryWriter {

    private static final String CHECKPOINT_LOG_PREFIX = ShortTermCheckpointTags.LOG_PREFIX;

    private final OffloadManager offloadManager;
    /** 沙箱 / offload 隔离键（= appId） */
    private final String sandboxSessionId;
    /** 本轮 message_session.session_id，写入 checkpoint.last_session_id */
    private final String checkpointSessionId;
    private final String conversationId;
    private final boolean structuredEnabled;
    private final CoreMemoryPipeline coreMemoryPipeline;
    private final ConversationCheckpointService checkpointService;
    private final GenieConfig genieConfig;

    public MemoryWriterImpl(OffloadManager offloadManager,
                            String sandboxSessionId,
                            String checkpointSessionId,
                            String conversationId,
                            boolean structuredEnabled,
                            CoreMemoryPipeline coreMemoryPipeline,
                            ConversationCheckpointService checkpointService,
                            GenieConfig genieConfig) {
        this.offloadManager = offloadManager;
        this.sandboxSessionId = sandboxSessionId;
        this.checkpointSessionId = checkpointSessionId;
        this.conversationId = conversationId;
        this.structuredEnabled = structuredEnabled;
        this.coreMemoryPipeline = coreMemoryPipeline;
        this.checkpointService = checkpointService;
        this.genieConfig = genieConfig;
    }

    /**
     * 捕获工具结果并写入 offload。
     *
     * @param pair 工具调用对（工具名 + 节点 ID + 结果），不能为 null
     */
    @Override
    public void captureToolResult(ToolPair pair) {
        if (!structuredEnabled || pair == null) {
            return;
        }
        offloadManager.addToolPair(pair);
        offloadManager.writeToolResult(pair);
        log.info("[MemoryV2][MemoryWriter] 工具结果已 offload sessionId={} tool={} nodeId={} resultLen={}",
                sandboxSessionId, pair.getToolName(), pair.getNodeId(),
                pair.getResult() != null ? pair.getResult().length() : 0);
    }

    /**
     * 捕获媒体产物。
     *
     * <p>events.jsonl 写入已废弃（对齐 v7 0.5/4.5），产物元数据由
     * {@code AgentContext.productFiles} 内存维护，前端文件列表走 SSE result 事件，不读事件日志
     * （故此处仅打日志，不落盘）。
     *
     * @param capture 产物捕获参数，不能为 null
     */
    @Override
    public void captureArtifact(ArtifactCapture capture) {
        if (!structuredEnabled || capture == null || capture.eventData() == null || capture.eventData().isEmpty()) {
            return;
        }
        log.info("[MemoryV2][MemoryWriter] artifact_produced fileId={} mediaType={} tool={} sessionId={}",
                capture.fileId(), capture.mediaType(), capture.toolName(), sandboxSessionId);
    }

    /**
     * 冲刷 offload 待处理数据。
     */
    @Override
    public void flushOffloadPending() {
        if (!structuredEnabled) {
            return;
        }
        if (offloadManager.shouldTriggerSummarization()) {
            log.info("[MemoryV2][MemoryWriter] offload 摘要触发 sessionId={}", sandboxSessionId);
        }
        offloadManager.flushPending();
    }

    /**
     * 回合统一收尾：Structured finishTurn + L0 双写。
     * P6 起 L4 History 已退役，不再 appendTurn。
     *
     * @param command 回合收尾命令，不能为 null
     */
    @Override
    public void finishTurn(TurnFinishCommand command) {
        if (command == null) {
            return;
        }
        if (structuredEnabled) {
            String userId = command.agentContext() != null ? command.agentContext().getUserId() : null;
            finishStructuredTurn(
                    command.userQuery(),
                    command.assistantText(),
                    command.turnIndex(),
                    userId);
        }
        saveCheckpointIfEnabled(command);
    }

    private void saveCheckpointIfEnabled(TurnFinishCommand command) {
        if (!genieConfig.isShortTermCheckpointEnabled() || checkpointService == null) {
            return;
        }
        if (command.runtimeMessages() == null || command.runtimeMessages().isEmpty()) {
            log.warn("{} skip save: runtimeMessages empty conversationId={} turnIndex={}",
                    CHECKPOINT_LOG_PREFIX, conversationId, command.turnIndex());
            return;
        }
        checkpointService.save(
                conversationId,
                checkpointSessionId,
                command.turnIndex(),
                command.runtimeMessages());
    }

    /**
     * 回合收尾（旧版，不携带 userId）。
     *
     * @deprecated 使用 {@link #finishTurn(TurnFinishCommand)}
     */
    @Override
    @Deprecated
    public void finishTurn(String userQuery, String assistantText, List<String> toolNames, int turnIndex) {
        finishStructuredTurn(userQuery, assistantText, turnIndex, null);
    }

    private void finishStructuredTurn(String userQuery, String assistantText, int turnIndex, String userId) {
        // v7 P4：agent_end 触发 core-L0 双写（JSONL + SQLite），并按节奏触发 L1
        if (coreMemoryPipeline != null) {
            // memory-core 隔离键 = userId（跨会话共享，v7 1.2）；匿名用户回退 sessionId 保证读写一致
            String coreWorkspaceId = StringUtils.defaultIfBlank(userId, sandboxSessionId);
            coreMemoryPipeline.recordMessage(coreWorkspaceId, checkpointSessionId, conversationId, "user", userQuery);
            coreMemoryPipeline.recordMessage(coreWorkspaceId, checkpointSessionId, conversationId, "assistant", assistantText);
        }

        log.info("[MemoryV2][MemoryWriter] structured finishTurn sandboxSessionId={} checkpointSessionId={} "
                        + "conversationId={} turnIndex={}",
                sandboxSessionId, checkpointSessionId, conversationId, turnIndex);
    }
}