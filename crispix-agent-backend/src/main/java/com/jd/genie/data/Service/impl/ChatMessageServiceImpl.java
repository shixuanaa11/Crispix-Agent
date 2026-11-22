package com.jd.genie.data.Service.impl;

import com.alibaba.fastjson.JSON;
import com.jd.genie.data.Service.AgentStreamEventService;
import com.jd.genie.data.Service.ChatMessageService;
import com.jd.genie.data.Service.MessagePlanService;
import com.jd.genie.data.Service.MessagePlanThoughtService;
import com.jd.genie.data.Service.MessageResultService;
import com.jd.genie.data.Service.MessageSessionService;
import com.jd.genie.data.Service.MessageSkillService;
import com.jd.genie.data.Service.MessageTaskService;
import com.jd.genie.data.Service.MessageTaskSummaryService;
import com.jd.genie.data.Service.MessageToolService;
import com.jd.genie.data.Service.MessageToolThoughtService;
import com.jd.genie.data.Service.PictureService;
import com.jd.genie.agent.stream.enums.AgentSessionRunStatus;
import com.jd.genie.data.entity.*;
import com.jd.genie.data.vo.AppDetailVo;
import com.jd.genie.data.vo.MessageDetailVo;
import com.jd.genie.model.dto.Attachment;
import com.mybatisflex.core.query.QueryWrapper;
import com.mybatisflex.spring.service.impl.ServiceImpl;

import com.jd.genie.data.mapper.ChatMessageMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 物理表 {@code message} 服务层实现。
 *
 * @author axuan
 */
@Slf4j
@Service
public class ChatMessageServiceImpl extends ServiceImpl<ChatMessageMapper, ChatMessage> implements ChatMessageService {

    @Autowired
    private MessageSessionService messageSessionService;

    @Autowired
    private PictureService pictureService;

    @Autowired
    private MessagePlanService messagePlanService;

    @Autowired
    private MessagePlanThoughtService messagePlanThoughtService;

    @Autowired
    private MessageTaskService messageTaskService;

    @Autowired
    private MessageTaskSummaryService messageTaskSummaryService;

    @Autowired
    private MessageToolThoughtService messageToolThoughtService;

    @Autowired
    private MessageToolService messageToolService;

    @Autowired
    private MessageSkillService messageSkillService;

    @Autowired
    private MessageResultService messageResultService;

    @Autowired
    private AgentStreamEventService agentStreamEventService;

    @Override
    public List<MessageDetailVo> queryByConversationId(String conversationId) {
        // 扁平历史：按 message_session 段顺序拼接所有 agent 消息
        List<ChatMessage> ordered = loadOrderedChatMessages(conversationId);
        return buildMessageDetailList(ordered);
    }

    @Override
    public List<AppDetailVo.MessageSegments> querySegmentsByConversationId(String conversationId) {
        if (conversationId == null || conversationId.isEmpty()) {
            return new ArrayList<>();
        }

        // 1. 查询该 conversation 下的所有 session，按创建时间排序
        QueryWrapper sessionQw = QueryWrapper.create()
                .where("conversation_id = ?", conversationId)
                .orderBy("created_at", true);
        List<MessageSession> sessions = messageSessionService.list(sessionQw);
        if (sessions == null || sessions.isEmpty()) {
            return new ArrayList<>();
        }

        // 2. 遍历每个 session，构建对应的 MessageSegments
        List<AppDetailVo.MessageSegments> segments = new ArrayList<>();
        for (MessageSession s : sessions) {
            // 调试日志：打印每个 session 的 attachments，便于排查问题
            log.debug("查询 session: sessionId={}, attachments={}, userQuery={}", 
                    s.getSessionId(), s.getAttachments(), s.getUserQuery());
            AppDetailVo.MessageSegments seg = buildSegmentBySession(s, conversationId);
            segments.add(seg);
        }
        return segments;
    }

    /**
     * 根据单个 MessageSession 构建完整的 MessageSegments（包含用户消息 + agent消息及载荷）
     */
    private AppDetailVo.MessageSegments buildSegmentBySession(MessageSession s, String conversationId) {
        AppDetailVo.MessageSegments seg = new AppDetailVo.MessageSegments();
        seg.setSessionId(s.getSessionId());
        seg.setAgentType(s.getAgentType());
        seg.setRequestId(s.getRequestId());
        seg.setRunStatus(s.getRunStatus() != null
                ? s.getRunStatus()
                : AgentSessionRunStatus.COMPLETED.code());
        seg.setLatestSeq(agentStreamEventService.latestSeq(s.getSessionId()));
        seg.setMessages(new ArrayList<>());

        // 1. 构建用户消息（段内第一条）
        // 从 session 的 attachments 字段获取附件
        List<String> fileIds = null;
        String attachmentsStr = s.getAttachments();
        if (attachmentsStr != null && !attachmentsStr.trim().isEmpty()) {
            try {
                fileIds = JSON.parseArray(attachmentsStr, String.class);
            } catch (Exception e) {
                log.warn("解析 session attachments 失败: sessionId={}, attachments={}, error={}", 
                        s.getSessionId(), attachmentsStr, e.getMessage());
                fileIds = null;
            }
        }
        
        List<Attachment> attachments = new ArrayList<>();
        if (fileIds != null && !fileIds.isEmpty()) {
            attachments = pictureService.resolveUserAttachmentsByFileIds(fileIds);
        }
        MessageDetailVo userMsg = MessageDetailVo.builder()
                .messageId("user:" + s.getSessionId())
                .conversationId(conversationId)
                .sessionId(s.getSessionId())
                .sessionOrder(0)
                .role("user")
                .agentType(s.getAgentType())
                .messageType("user")
                .createdAt(s.getCreatedAt())
                .userPayload(MessageDetailVo.UserPayload.builder()
                        .content(s.getUserQuery())
                        .attachments(attachments)
                        .build())
                .build();
        seg.getMessages().add(userMsg);

        // 2. 根据 sessionId 查询该段的 agent 消息
        QueryWrapper msgQw = QueryWrapper.create()
                .eq("session_id", s.getSessionId())
                .orderBy("session_order", true);
        List<ChatMessage> agentMessages = list(msgQw);

        // 3. 遍历消息，查询载荷并组装
        if (agentMessages != null) {
            for (ChatMessage m : agentMessages) {
                if (m == null) continue;
                MessageDetailVo detail = buildMessageDetail(m);
                seg.getMessages().add(detail);
            }
        }

        return seg;
    }



    @Override
    public List<MessageDetailVo> queryBySessionId(String sessionId) {
        QueryWrapper queryWrapper = QueryWrapper.create()
                .where("session_id = ?", sessionId)
                .orderBy("created_at", true)
                .orderBy("session_order", true);

        List<ChatMessage> messages = list(queryWrapper);
        return buildMessageDetailList(messages);
    }

    @Override
    public MessageDetailVo queryByMessageId(String messageId) {
        ChatMessage message = getById(messageId);
        if (message == null) {
            return null;
        }
        return buildMessageDetail(message);
    }

    /**
     * 按 message_session 段顺序拼接该 conversationId 下的所有 agent 消息（ChatMessage）。
     * - session 顺序：message_session.created_at 升序
     * - 段内顺序：message.session_order（兜底 created_at）
     */
    private List<ChatMessage> loadOrderedChatMessages(String conversationId) {
        if (conversationId == null || conversationId.isEmpty()) {
            return new ArrayList<>();
        }
        QueryWrapper sessionQw = QueryWrapper.create()
                .where("conversation_id = ?", conversationId)
                .orderBy("created_at", true);
        List<MessageSession> sessions = messageSessionService.list(sessionQw);
        if (sessions == null || sessions.isEmpty()) {
            return new ArrayList<>();
        }

        List<String> sessionIds = new ArrayList<>();
        for (MessageSession s : sessions) {
            if (s == null || s.getSessionId() == null) continue;
            sessionIds.add(s.getSessionId());
        }
        if (sessionIds.isEmpty()) {
            return new ArrayList<>();
        }

        QueryWrapper msgQw = QueryWrapper.create()
                .where("conversation_id = ?", conversationId)
                // 同上：避免使用 in (?) 绑定 List 导致 IN 条件失效
                .orderBy("created_at", true)
                .orderBy("session_order", true);
        List<ChatMessage> messages = list(msgQw);
        if (messages == null || messages.isEmpty()) {
            return new ArrayList<>();
        }

        Map<String, List<ChatMessage>> bySession = new HashMap<>();
        for (ChatMessage m : messages) {
            if (m == null || m.getSessionId() == null) continue;
            bySession.computeIfAbsent(m.getSessionId(), k -> new ArrayList<>()).add(m);
        }

        List<ChatMessage> ordered = new ArrayList<>();
        for (String sid : sessionIds) {
            List<ChatMessage> group = bySession.get(sid);
            if (group != null && !group.isEmpty()) {
                ordered.addAll(group);
            }
        }
        return ordered;
    }


    /**
     * 批量构建消息详情列表
     */
    private List<MessageDetailVo> buildMessageDetailList(List<ChatMessage> messages) {
        List<MessageDetailVo> result = new ArrayList<>();
        for (ChatMessage message : messages) {
            MessageDetailVo detail = buildMessageDetail(message);
            result.add(detail);
        }
        return result;
    }

    /**
     * 构建单条消息详情（包含载荷）
     */
    private MessageDetailVo buildMessageDetail(ChatMessage message) {
        MessageDetailVo.MessageDetailVoBuilder builder = MessageDetailVo.builder()
                .messageId(message.getMessageId())
                .conversationId(message.getConversationId())
                .sessionId(message.getSessionId())
                .sessionOrder(message.getSessionOrder())
                .role(message.getRole())
                .agentType(message.getAgentType())
                .messageType(message.getMessageType())
                .createdAt(message.getCreatedAt());

        // 根据 messageType 查询对应载荷
        String messageType = message.getMessageType();
        String messageId = message.getMessageId();

        if (messageType != null) {
            switch (messageType) {
                case "plan":
                    builder.planPayload(queryPlanPayload(messageId));
                    break;
                case "plan_thought":
                    builder.planThoughtPayload(queryPlanThoughtPayload(messageId));
                    break;
                case "task":
                    builder.taskPayload(queryTaskPayload(messageId));
                    break;
                case "task_summary":
                    builder.taskSummaryPayload(queryTaskSummaryPayload(messageId));
                    break;
                case "tool_thought":
                    builder.toolThoughtPayload(queryToolThoughtPayload(messageId));
                    break;
                case "image":
                case "tool_result":
                case "image_ocr":
                case "prompt_opt_tool":
                    builder.toolPayload(queryToolPayload(messageId));
                    break;
                case "skill":
                    builder.skillPayload(querySkillPayload(messageId));
                    break;
                case "result":
                    builder.resultPayload(queryResultPayload(messageId));
                    break;
                default:
                    log.warn("Unknown message type: {}", messageType);
            }
        }

        return builder.build();
    }

    /**
     * 查询 plan 载荷
     */
    private MessageDetailVo.PlanPayload queryPlanPayload(String messageId) {
        QueryWrapper queryWrapper = QueryWrapper.create()
                .where("message_id = ?", messageId);
        MessagePlan plan = messagePlanService.getOne(queryWrapper);
        if (plan == null) {
            return null;
        }
        return MessageDetailVo.PlanPayload.builder()
                .title(plan.getTitle())
                .stages(JSON.parseArray(plan.getStages(), String.class))
                .steps(JSON.parseArray(plan.getSteps(), String.class))
                .stepStatus(JSON.parseArray(plan.getStepStatus(), String.class))
                .notes(plan.getNotes())
                .build();
    }

    /**
     * 查询 plan_thought 载荷
     */
    private MessageDetailVo.ThoughtPayload queryPlanThoughtPayload(String messageId) {
        QueryWrapper queryWrapper = QueryWrapper.create()
                .where("message_id = ?", messageId);
        MessagePlanThought thought = messagePlanThoughtService.getOne(queryWrapper);
        if (thought == null) {
            return null;
        }
        return MessageDetailVo.ThoughtPayload.builder()

                .thoughtText(thought.getThoughtText())
                .build();
    }

    /**
     * 查询 task 载荷
     */
    private MessageDetailVo.TaskPayload queryTaskPayload(String messageId) {
        QueryWrapper queryWrapper = QueryWrapper.create()
                .where("message_id = ?", messageId);
        MessageTask task = messageTaskService.getOne(queryWrapper);
        if (task == null) {
            return null;
        }
        return MessageDetailVo.TaskPayload.builder()
                .taskText(task.getTaskText())
                .build();
    }

    /**
     * 查询 task_summary 载荷
     */
    private MessageDetailVo.TaskSummaryPayload queryTaskSummaryPayload(String messageId) {
        QueryWrapper queryWrapper = QueryWrapper.create()
                .where("message_id = ?", messageId);
        MessageTaskSummary summary = messageTaskSummaryService.getOne(queryWrapper);
        if (summary == null) {
            return null;
        }
        return MessageDetailVo.TaskSummaryPayload.builder()
                .taskSummary(summary.getTaskSummary())
                .fileListJson(summary.getFileListJson())
                .build();
    }

    /**
     * 查询 tool_thought 载荷
     */
    private MessageDetailVo.ThoughtPayload queryToolThoughtPayload(String messageId) {
        QueryWrapper queryWrapper = QueryWrapper.create()
                .where("message_id = ?", messageId);
        MessageToolThought thought = messageToolThoughtService.getOne(queryWrapper);
        if (thought == null) {
            return null;
        }
        return MessageDetailVo.ThoughtPayload.builder()
                .thoughtText(thought.getThoughtText())
                .build();
    }

    /**
     * 查询 tool 类型载荷
     */
    private MessageDetailVo.ToolPayload queryToolPayload(String messageId) {
        QueryWrapper queryWrapper = QueryWrapper.create()
                .where("message_id = ?", messageId);
        MessageTool tool = messageToolService.getOne(queryWrapper);
        if (tool == null) {
            return null;
        }
        return MessageDetailVo.ToolPayload.builder()
                .toolName(tool.getToolName())
                .callId(tool.getCallId())
                .toolType(tool.getToolType())
                .displayName(tool.getDisplayName())
                .status(tool.getStatus())
                .errorMessage(tool.getErrorMessage())
                .toolParam(tool.getToolParam())
                .toolResultText(tool.getToolResultText())
                .resultMap(tool.getResultMap())
                .imageUrl(tool.getImageUrl())
                .build();
    }

    /**
     * 查询 skill 载荷
     */
    private MessageDetailVo.SkillPayload querySkillPayload(String messageId) {
        QueryWrapper queryWrapper = QueryWrapper.create()
                .where("message_id = ?", messageId);
        MessageSkill skill = messageSkillService.getOne(queryWrapper);
        if (skill == null) {
            return null;
        }
        Object resultMap = skill.getResultMap();
        String skillName = skill.getSkillKey();
        String content = null;
        if (resultMap instanceof String json && !json.isBlank()) {
            try {
                com.alibaba.fastjson.JSONObject obj = JSON.parseObject(json);
                if (obj.containsKey("skillName")) {
                    skillName = obj.getString("skillName");
                }
                if (obj.containsKey("content")) {
                    content = obj.getString("content");
                }
                resultMap = obj;
            } catch (Exception ignored) {
                // 保留原始字符串
            }
        }
        return MessageDetailVo.SkillPayload.builder()
                .skillKey(skill.getSkillKey())
                .skillName(skillName)
                .content(content)
                .resultMap(resultMap)
                .skillParam(skill.getSkillParam())
                .build();
    }

    /**
     * 查询 result 载荷
     */
    private MessageDetailVo.ResultPayload queryResultPayload(String messageId) {
        QueryWrapper queryWrapper = QueryWrapper.create()
                .eq("message_id", messageId);
        MessageResult result = messageResultService.getOne(queryWrapper);
        if (result == null) {
            return null;
        }
        return MessageDetailVo.ResultPayload.builder()
                .resultText(result.getResultText())
                .fileListJson(result.getFileListJson())
                .build();
    }
}
