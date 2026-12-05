package com.jd.genie.agent.memory.pipeline;

import com.jd.genie.agent.agent.BaseAgent;
import com.jd.genie.agent.dto.Message;
import com.jd.genie.agent.memory.history.HistoryHydrator;
import com.jd.genie.agent.memory.history.LegacySessionHydrator;
import com.jd.genie.agent.memory.history.NoOpHistoryHydrator;
import com.jd.genie.agent.memory.history.StandardHistoryHydrator;
import com.jd.genie.agent.memory.history.checkpoint.ConversationCheckpointService;
import com.jd.genie.config.GenieConfig;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.config.ConfigurableBeanFactory;
import org.springframework.context.annotation.Scope;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * 极简短期记忆门面（prototype Bean，per-session）。
 *
 * <p>仅负责两件事：
 * <ol>
 *   <li>回合开始：通过 {@link HistoryHydrator} 从 MySQL {@code conversation_checkpoint} 恢复历史消息；</li>
 *   <li>回合结束：通过 {@link ConversationCheckpointService} 原子 UPSERT 最新运行时消息快照。</li>
 * </ol>
 */
@Slf4j
@Component
@Scope(ConfigurableBeanFactory.SCOPE_PROTOTYPE)
@RequiredArgsConstructor
public class MemoryPipeline implements AutoCloseable {

    private final ConversationCheckpointService checkpointService;
    private final LegacySessionHydrator legacySessionHydrator;
    private final GenieConfig genieConfig;

    private String conversationId;
    private String currentSessionId;
    private HistoryHydrator historyHydrator = new NoOpHistoryHydrator();

    public void init(String conversationId, String sandboxSessionId, String currentSessionId) {
        this.conversationId = conversationId;
        this.currentSessionId = currentSessionId;
        if (genieConfig.isShortTermCheckpointEnabled()) {
            this.historyHydrator = new StandardHistoryHydrator(
                    checkpointService, legacySessionHydrator, genieConfig, conversationId, currentSessionId);
        } else {
            this.historyHydrator = new NoOpHistoryHydrator();
        }
    }

    public HistoryHydrator history() {
        return historyHydrator;
    }

    public int resolveTurnIndex(BaseAgent agent) {
        return TurnIndexResolver.resolve(agent);
    }

    public void saveCheckpoint(int turnIndex, List<Message> runtimeMessages) {
        if (!genieConfig.isShortTermCheckpointEnabled() || checkpointService == null) {
            return;
        }
        if (runtimeMessages == null || runtimeMessages.isEmpty()) {
            return;
        }
        checkpointService.save(conversationId, currentSessionId, turnIndex, runtimeMessages);
    }

    @Override
    public void close() {
        // stateless MySQL checkpoint: nothing to release
    }
}
