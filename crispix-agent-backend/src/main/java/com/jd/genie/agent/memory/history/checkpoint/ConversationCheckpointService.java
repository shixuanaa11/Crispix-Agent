package com.jd.genie.agent.memory.history.checkpoint;

import com.jd.genie.agent.dto.Message;
import com.jd.genie.config.GenieConfig;
import com.jd.genie.data.entity.ConversationCheckpoint;
import com.jd.genie.data.mapper.ConversationCheckpointMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.List;

/**
 * conversation 级短期记忆 checkpoint 读写（LangGraph checkpointer 对齐）。
 *
 * <p>与产品历史表（{@code message_session} / {@code message}）分离：
 * hydrate 读、{@code MemoryWriterImpl.finishTurn} 写。
 * 会话逻辑删除时由 {@link com.jd.genie.data.Service.impl.ConversationServiceImpl} 联动 {@link #deleteByConversationId}。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ConversationCheckpointService {

    private static final String LOG_PREFIX = ShortTermCheckpointTags.LOG_PREFIX;

    private final ConversationCheckpointMapper checkpointMapper;
    private final GenieConfig genieConfig;

    /**
     * 按 conversationId 加载 checkpoint 消息列表。
     *
     * @param conversationId 对话 ID（= appId）
     * @return 反序列化后的 Message 列表；无数据或异常时返回空列表
     */
    public List<Message> loadMessages(String conversationId) {
        if (StringUtils.isBlank(conversationId)) {
            return List.of();
        }
        try {
            ConversationCheckpoint row = checkpointMapper.selectByConversationId(conversationId);
            if (row == null || StringUtils.isBlank(row.getMessagesJson())) {
                return List.of();
            }
            List<Message> messages = ConversationCheckpointMessageCodec.deserialize(row.getMessagesJson());
            if (messages.isEmpty()) {
                return List.of();
            }
            log.info("{} loaded conversationId={} messages={}",
                    LOG_PREFIX, conversationId, messages.size());
            return messages;
        } catch (Exception e) {
            log.warn("{} load failed conversationId={}: {}",
                    LOG_PREFIX, conversationId, e.getMessage());
            return List.of();
        }
    }

    /**
     * UPSERT checkpoint（整段 runtime messages[] 覆盖写，不含 ephemeral 消息）。
     *
     * @param conversationId   对话 ID
     * @param lastSessionId    最近写入的 message_session.session_id
     * @param turnCount        当前 turnIndex
     * @param runtimeMessages  Agent 运行时 memory.messages（finishTurn 传入）
     */
    public void save(String conversationId, String lastSessionId, int turnCount, List<Message> runtimeMessages) {
        if (StringUtils.isBlank(conversationId) || runtimeMessages == null || runtimeMessages.isEmpty()) {
            return;
        }
        try {
            List<Message> prepared = ConversationCheckpointMessageCodec.prepareForSave(
                    runtimeMessages, genieConfig.getShortTermCheckpointMaxMessages());
            if (prepared.isEmpty()) {
                log.warn("{} skip save: all messages filtered (ephemeral?) conversationId={}",
                        LOG_PREFIX, conversationId);
                return;
            }
            String json = ConversationCheckpointMessageCodec.serialize(prepared);
            LocalDateTime now = LocalDateTime.now();

            ConversationCheckpoint existing = checkpointMapper.selectByConversationId(conversationId);
            if (existing == null) {
                ConversationCheckpoint row = ConversationCheckpoint.builder()
                        .conversationId(conversationId)
                        .messagesJson(json)
                        .messageCount(prepared.size())
                        .lastSessionId(lastSessionId)
                        .turnCount(turnCount)
                        .createdAt(now)
                        .updatedAt(now)
                        .build();
                checkpointMapper.insert(row);
            } else {
                existing.setMessagesJson(json);
                existing.setMessageCount(prepared.size());
                existing.setLastSessionId(lastSessionId);
                existing.setTurnCount(turnCount);
                existing.setUpdatedAt(now);
                checkpointMapper.update(existing);
            }
            log.info("{} saved conversationId={} messages={} turnCount={}",
                    LOG_PREFIX, conversationId, prepared.size(), turnCount);
        } catch (Exception e) {
            log.warn("{} save failed conversationId={}: {}",
                    LOG_PREFIX, conversationId, e.getMessage());
        }
    }

    /**
     * 删除 conversation 对应的 checkpoint（会话逻辑删除时联动清理）。
     */
    public void deleteByConversationId(String conversationId) {
        if (StringUtils.isBlank(conversationId)) {
            return;
        }
        try {
            int rows = checkpointMapper.deleteByConversationId(conversationId);
            if (rows > 0) {
                log.info("{} deleted conversationId={} rows={}", LOG_PREFIX, conversationId, rows);
            }
        } catch (Exception e) {
            log.warn("{} delete failed conversationId={}: {}",
                    LOG_PREFIX, conversationId, e.getMessage());
        }
    }
}
