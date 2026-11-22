package com.jd.genie.agent.memory.history;

import com.jd.genie.agent.agent.AgentContext;
import com.jd.genie.agent.agent.BaseAgent;
import com.jd.genie.agent.dto.Message;
import com.jd.genie.agent.memory.history.checkpoint.ConversationCheckpointService;
import com.jd.genie.agent.memory.history.checkpoint.ShortTermCheckpointTags;
import com.jd.genie.agent.memory.history.dto.HistoryHydrationResult;
import com.jd.genie.config.GenieConfig;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;

import java.util.List;

/**
 * {@link HistoryHydrator} 默认实现：优先 {@code conversation_checkpoint}，miss 时回退产品表历史（legacy fallback）。
 *
 * <p>legacy fallback 命中后会立即将结果回填进 checkpoint（见 {@link #backfillCheckpoint}），
 * 使该 conversation 后续轮次直接命中 checkpoint——即"完成一次 legacy → checkpoint 迁移"，
 * 而不是每轮都重复读产品表。可通过 {@code short_term.legacy_fallback_enabled=false} 彻底关闭该兜底路径。
 */
@Slf4j
public class StandardHistoryHydrator implements HistoryHydrator {

    private static final String LOG_PREFIX = ShortTermCheckpointTags.LOG_PREFIX;

    private final ConversationCheckpointService checkpointService;
    private final LegacySessionHydrator legacySessionHydrator;
    private final GenieConfig genieConfig;
    private final String conversationId;
    private final String currentSessionId;

    private HistoryHydrationResult lastHydration = HistoryHydrationResult.skipped();

    public StandardHistoryHydrator(ConversationCheckpointService checkpointService,
                                   LegacySessionHydrator legacySessionHydrator,
                                   GenieConfig genieConfig,
                                   String conversationId,
                                   String currentSessionId) {
        this.checkpointService = checkpointService;
        this.legacySessionHydrator = legacySessionHydrator;
        this.genieConfig = genieConfig;
        this.conversationId = conversationId;
        this.currentSessionId = currentSessionId;
    }

    @Override
    public HistoryHydrationResult hydrate(BaseAgent agent, AgentContext agentContext) {
        if (agent == null || StringUtils.isBlank(conversationId)) {
            lastHydration = HistoryHydrationResult.skipped();
            return lastHydration;
        }

        if (!genieConfig.isShortTermCheckpointEnabled() || checkpointService == null) {
            lastHydration = HistoryHydrationResult.skipped();
            log.warn("{} checkpoint 未开启，跳过 hydrate conversationId={}", LOG_PREFIX, conversationId);
            return lastHydration;
        }

        agent.getMemory().clear();

        List<Message> messages = checkpointService.loadMessages(conversationId);
        if (!messages.isEmpty()) {
            agent.getMemory().addMessages(messages);
            lastHydration = HistoryHydrationResult.checkpoint(messages.size());
            log.info("{} checkpoint hydrate conversationId={} messages={}",
                    LOG_PREFIX, conversationId, messages.size());
            return lastHydration;
        }

        if (!genieConfig.isShortTermLegacyFallbackEnabled()) {
            lastHydration = HistoryHydrationResult.skipped();
            log.warn("{} checkpoint miss 且 legacy_fallback 已禁用，本轮无历史注入 conversationId={} "
                            + "currentSessionId={}（若为存量会话未回填，请检查是否误关闭该开关）",
                    LOG_PREFIX, conversationId, currentSessionId);
            return lastHydration;
        }

        if (legacySessionHydrator != null && StringUtils.isNotBlank(currentSessionId)) {
            int legacyCount = legacySessionHydrator.hydrate(agent, conversationId, currentSessionId);
            if (legacyCount > 0) {
                lastHydration = HistoryHydrationResult.legacyFallback(legacyCount);
                log.warn("{} checkpoint miss → legacy_fallback 命中，即将回填 checkpoint conversationId={} "
                                + "currentSessionId={} messages={}",
                        LOG_PREFIX, conversationId, currentSessionId, legacyCount);
                backfillCheckpoint(agent, currentSessionId);
                return lastHydration;
            }
        }

        lastHydration = HistoryHydrationResult.skipped();
        log.info("{} checkpoint miss conversationId={} currentSessionId={}（首轮或尚无持久化）",
                LOG_PREFIX, conversationId, currentSessionId);
        return lastHydration;
    }

    /**
     * legacy_fallback 命中后，将刚注入的历史一次性回填进 {@code conversation_checkpoint}，
     * 完成该 conversation 的 legacy → checkpoint 迁移：后续轮次将直接命中 checkpoint，不再重复走 fallback。
     *
     * <p>{@code turnCount} 回填为 0（非真实回合序号，仅标记"由 legacy 回填"），
     * 首次真实 {@code finishTurn} 时会以正确的 turnCount 覆盖。
     */
    private void backfillCheckpoint(BaseAgent agent, String sessionIdForBackfill) {
        List<Message> messages = agent.getMemory().getMessages();
        if (messages == null || messages.isEmpty()) {
            return;
        }
        try {
            checkpointService.save(conversationId, sessionIdForBackfill, 0, messages);
            log.info("{} legacy → checkpoint 回填完成 conversationId={} messages={}",
                    LOG_PREFIX, conversationId, messages.size());
        } catch (Exception e) {
            log.warn("{} legacy → checkpoint 回填失败 conversationId={}: {}",
                    LOG_PREFIX, conversationId, e.getMessage());
        }
    }

    @Override
    public HistoryHydrationResult lastHydration() {
        return lastHydration;
    }
}
