package com.jd.genie.agent.memory.history;

import com.alibaba.fastjson.JSON;
import com.jd.genie.agent.agent.BaseAgent;
import com.jd.genie.agent.dto.Memory;
import com.jd.genie.agent.dto.Message;
import com.jd.genie.agent.memory.history.checkpoint.ShortTermCheckpointTags;
import com.jd.genie.config.GenieConfig;
import com.jd.genie.data.Service.ChatMessageService;
import com.jd.genie.data.Service.MessageResultService;
import com.jd.genie.data.Service.MessageSessionService;
import com.jd.genie.data.Service.PictureService;
import com.jd.genie.data.entity.ChatMessage;
import com.jd.genie.data.entity.MessageResult;
import com.jd.genie.data.entity.MessageSession;
import com.mybatisflex.core.query.QueryWrapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Legacy MySQL 历史会话注入器（{@code conversation_checkpoint} miss 时的 legacy_fallback 兜底）。
 *
 * <p>产品表 {@code message_session} / {@code message_result} 主要服务前端 UI；
 * checkpoint 未命中时（如存量会话尚未产生 checkpoint 记录）仍可用于恢复基本多轮 user/assistant 对，
 * 命中后由调用方（{@code StandardHistoryHydrator}）一次性回填进 checkpoint，完成迁移。
 * 可通过 {@code short_term.legacy_fallback_enabled=false} 整体关闭本兜底路径。</p>
 *
 * @author axuan
 * @since 1.0.0
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class LegacySessionHydrator {

    private static final String LOG_PREFIX = ShortTermCheckpointTags.LOG_PREFIX;

    /** 最终结果消息类型标识 */
    private static final String RESULT_MESSAGE_TYPE = "result";

    /** 会话持久化服务 */
    private final MessageSessionService messageSessionService;
    /** 聊天消息持久化服务 */
    private final ChatMessageService chatMessageService;
    /** 消息结果持久化服务 */
    private final MessageResultService messageResultService;
    /** 图片持久化服务 */
    private final PictureService pictureService;
    /** Genie 全局配置 */
    private final GenieConfig genieConfig;

    /**
     * 将历史会话消息注入 Agent。
     *
     * @param agent             目标 Agent，可为 null（为 null 时返回 0）
     * @param conversationId    会话唯一标识，可为 null
     * @param currentSessionId  当前 session 标识（历史注入会排除该 session），可为 null
     * @return 注入的历史消息条数
     */
    public int hydrate(BaseAgent agent, String conversationId, String currentSessionId) {
        if (agent == null) {
            return 0;
        }
        return hydrate(agent.getMemory(), conversationId, currentSessionId);
    }

    /**
     * 将历史会话消息注入指定的内存消息列表。
     *
     * @param memory            目标内存消息容器，可为 null（为 null 或 conversationId/currentSessionId 为空时返回 0）
     * @param conversationId    会话唯一标识，可为 null
     * @param currentSessionId  当前 session 标识（历史注入会排除该 session），可为 null
     * @return 注入的历史消息条数
     */
    public int hydrate(Memory memory, String conversationId, String currentSessionId) {
        if (memory == null || StringUtils.isAnyBlank(conversationId, currentSessionId)) {
            return 0;
        }
        List<Message> prior = loadPriorTurnMessages(conversationId, currentSessionId);
        if (prior.isEmpty()) {
            return 0;
        }
        memory.addMessages(prior);
        log.info("{} legacy_fallback hydrated conversationId={} currentSessionId={} messages={}",
                LOG_PREFIX, conversationId, currentSessionId, prior.size());
        return prior.size();
    }

    /**
     * 从 MySQL 加载当前会话之前的若干轮历史消息（受配置轮数与字符数限制）。
     *
     * @param conversationId    会话唯一标识，可为 null
     * @param currentSessionId  当前 session 标识，可为 null
     * @return 历史消息列表；无历史时返回空列表
     */
    private List<Message> loadPriorTurnMessages(String conversationId, String currentSessionId) {
        QueryWrapper sessionQw = QueryWrapper.create()
                .where("conversation_id = ?", conversationId)
                .orderBy("created_at", true);
        List<MessageSession> sessions = messageSessionService.list(sessionQw);
        if (sessions == null || sessions.isEmpty()) {
            return List.of();
        }

        List<MessageSession> priorSessions = new ArrayList<>();
        for (MessageSession session : sessions) {
            if (session == null || session.getSessionId() == null) {
                continue;
            }
            if (currentSessionId.equals(session.getSessionId())) {
                continue;
            }
            priorSessions.add(session);
        }
        if (priorSessions.isEmpty()) {
            return List.of();
        }

        int maxTurns = Math.max(1, genieConfig.getSessionMemoryMaxTurns());
        if (priorSessions.size() > maxTurns) {
            priorSessions = priorSessions.subList(priorSessions.size() - maxTurns, priorSessions.size());
        }

        List<Message> messages = new ArrayList<>();
        int maxChars = Math.max(256, genieConfig.getSessionMemoryMaxAssistantCharsPerTurn());

        for (MessageSession session : priorSessions) {
            String userQuery = session.getUserQuery();
            if (StringUtils.isBlank(userQuery)) {
                continue;
            }
            List<String> imageUrls = resolveSessionImageUrls(session);
            if (imageUrls.isEmpty()) {
                messages.add(Message.userMessage(userQuery.trim(), null));
            } else {
                List<String> fileIds = resolveSessionFileIds(session);
                StringBuilder msgText = new StringBuilder(userQuery.trim());
                msgText.append("\n\n【历史上传的附件】\n");
                int idx = 1;
                for (int i = 0; i < imageUrls.size(); i++) {
                    String url = imageUrls.get(i);
                    if (StringUtils.isBlank(url)) {
                        continue;
                    }
                    msgText.append(idx++).append(". ");
                    String fileId = (i < fileIds.size()) ? fileIds.get(i) : null;
                    if (StringUtils.isNotBlank(fileId)) {
                        msgText.append("fileId: ").append(fileId);
                    } else {
                        msgText.append("URL: ").append(url);
                    }
                    msgText.append("\n");
                }
                messages.add(Message.userMessageWithImages(msgText.toString(), imageUrls));
            }

            String assistantText = resolveFinalAssistantText(session.getSessionId(), maxChars);
            if (StringUtils.isNotBlank(assistantText)) {
                messages.add(Message.assistantMessage(assistantText, null));
            } else {
                messages.add(Message.assistantMessage("（该轮对话未保存到最终结果，仅保留用户提问。）", null));
            }
        }
        return messages;
    }

    /**
     * 解析会话 attachments 对应的图片 URL 列表。
     *
     * @param session 会话，不能为 null
     * @return 图片 URL 列表；无附件或解析失败时返回空列表
     */
    private List<String> resolveSessionImageUrls(MessageSession session) {
        String attachmentsStr = session.getAttachments();
        if (StringUtils.isBlank(attachmentsStr)) {
            return Collections.emptyList();
        }
        List<String> fileIds;
        try {
            fileIds = JSON.parseArray(attachmentsStr, String.class);
        } catch (Exception e) {
            log.warn("[Memory][LegacyHydrator] 解析 attachments 失败 sessionId={}: {}",
                    session.getSessionId(), e.getMessage());
            return Collections.emptyList();
        }
        if (fileIds == null || fileIds.isEmpty()) {
            return Collections.emptyList();
        }
        try {
            List<String> urls = pictureService.getImageUrlsByFileIds(fileIds);
            return urls != null ? urls : Collections.emptyList();
        } catch (Exception e) {
            log.warn("[Memory][LegacyHydrator] 查询图片 URL 失败 sessionId={}: {}",
                    session.getSessionId(), e.getMessage());
            return Collections.emptyList();
        }
    }

    /**
     * 解析会话 attachments 中的 fileId 列表。
     *
     * @param session 会话，不能为 null
     * @return fileId 列表；无附件或解析失败时返回空列表
     */
    private List<String> resolveSessionFileIds(MessageSession session) {
        String attachmentsStr = session.getAttachments();
        if (StringUtils.isBlank(attachmentsStr)) {
            return Collections.emptyList();
        }
        try {
            List<String> fileIds = JSON.parseArray(attachmentsStr, String.class);
            return fileIds != null ? fileIds : Collections.emptyList();
        } catch (Exception e) {
            log.warn("[Memory][LegacyHydrator] 解析 fileIds 失败 sessionId={}: {}",
                    session.getSessionId(), e.getMessage());
            return Collections.emptyList();
        }
    }

    /**
     * 解析会话最终结果文本（超长截断）。
     *
     * @param sessionId 会话标识，不能为 null
     * @param maxChars  允许的最大字符数，单位：字符
     * @return 结果文本；无最终结果时返回 {@code null}
     */
    private String resolveFinalAssistantText(String sessionId, int maxChars) {
        QueryWrapper msgQw = QueryWrapper.create()
                .where("session_id = ?", sessionId)
                .and("message_type = ?", RESULT_MESSAGE_TYPE)
                .orderBy("session_order", false);
        List<ChatMessage> rows = chatMessageService.list(msgQw);
        if (rows == null || rows.isEmpty()) {
            return null;
        }
        ChatMessage chatMessage = rows.get(0);
        if (chatMessage == null || StringUtils.isBlank(chatMessage.getMessageId())) {
            return null;
        }
        QueryWrapper resQw = QueryWrapper.create().where("message_id = ?", chatMessage.getMessageId());
        MessageResult result = messageResultService.getOne(resQw);
        if (result == null || StringUtils.isBlank(result.getResultText())) {
            return null;
        }
        String text = result.getResultText().trim();
        if (text.length() > maxChars) {
            return text.substring(0, maxChars) + "\n…(已截断)";
        }
        return text;
    }
}
