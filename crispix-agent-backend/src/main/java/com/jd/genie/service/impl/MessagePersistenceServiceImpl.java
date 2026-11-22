package com.jd.genie.service.impl;

import com.alibaba.fastjson.JSON;
import com.jd.genie.agent.enums.ToolEventType;
import com.jd.genie.common.ErrorCode;
import com.jd.genie.data.Service.*;
import com.jd.genie.data.Service.MessageSkillService;
import com.jd.genie.data.entity.*;
import com.jd.genie.data.entity.MessageSkill;
import com.jd.genie.exception.BesinessException;
import com.jd.genie.model.req.AgentRequest;
import com.jd.genie.model.response.AgentResponse;
import com.jd.genie.service.MessagePersistenceService;
import com.mybatisflex.core.query.QueryWrapper;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.Map;

import static com.mybatisflex.core.query.QueryMethods.max;


/**
 * 历史记录，持久化存储类
 * @author axuan
 */
@Service
@Slf4j
public class MessagePersistenceServiceImpl implements MessagePersistenceService {
    @Resource
    private ChatMessageService chatMessageService;
    @Resource
    private ConversationService conversationService;
    @Resource
    private MessageResultService messageResultService;
    @Resource
    private MessagePlanService messagePlanService;
    @Resource
    private MessageTaskService messageTaskService;
    @Resource
    private MessageTaskSummaryService messageTaskSummaryService;
    @Resource
    private MessagePlanThoughtService messagePlanThoughtService;
    @Resource
    private MessageToolThoughtService messageToolThoughtService;
    @Resource
    private MessageToolService messageToolService;
    @Resource
    private PictureService pictureService;
    @Resource
    private MessageSessionService messageSessionService;
    @Resource
    private MessageSkillService messageSkillService;

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void persistFinal(AgentRequest request, AgentResponse response, String finalResult) {
        // 获取唯一id
          // 会话id（与 message_session.session_id 对应）
        String sessionId = request.getSessionId();
          // 消息类型
        String messageType = response.getMessageType();
          // 消息id，每一段消息唯一
        String messageId = response.getMessageId();

        // 获取当前会话的最大顺序号，实现自增
        QueryWrapper queryWrapper = QueryWrapper.create()
                .select(max("session_order"))
                .eq("session_id",sessionId);
        Object maxOrderObj = chatMessageService.getMapper().selectObjectByQuery(queryWrapper);
        int currentOrder = (maxOrderObj == null) ? 1 : Integer.parseInt(maxOrderObj.toString()) + 1;

        int inputTok = response.getInputTokens() != null ? response.getInputTokens() : 0;
        int outputTok = response.getOutputTokens() != null ? response.getOutputTokens() : 0;
        int totalTok = response.getTotalTokens() != null ? response.getTotalTokens() : 0;

        ChatMessage cm = ChatMessage.builder()
                .sessionId(sessionId)
                .messageId(messageId)
                // 关键：补齐 conversationId，保证可按项目维度查询消息
                .conversationId(request.getAppId())
                .role("assistant")
                .sessionOrder(currentOrder)
                .agentType(request.getAgentType())
                .messageType(messageType)
                .inputTokens(inputTok)
                .outputTokens(outputTok)
                .totalTokens(totalTok)
                .createdAt(LocalDateTime.now())
                .build();
            // 消息入库
            boolean save = chatMessageService.save(cm);
            if (!save){
                log.error("会话消息保存失败，失败的消息类型：{}，消息id:{},会话id:{}",messageType,messageId,sessionId);
                throw new BesinessException(ErrorCode.OPERATION_ERROR,"消息保存到数据库失败");
            }
            log.info("会话消息成功入库，消息类型:{}，消息id:{},会话id:{}",messageType,messageId,sessionId);

        messageSessionService.addLlmTokens(sessionId, inputTok, outputTok, totalTok);

       // 根据消息类型，指定存储
        switch (messageType) {
            // PLAN_SOLVE的计划思考
            case "plan_thought": {
                MessagePlanThought e = MessagePlanThought.builder()
                        .sessionId(sessionId)
                        .messageId(messageId)
                        .thoughtText(response.getPlanThought())
                        .createdAt(LocalDateTime.now())
                        .build();
                try {
                    messagePlanThoughtService.save(e);
                    log.info("plan_thought消息成功入库");
                } catch (Exception ex) {
                    log.error("plan_thought消息保存失败，失败的消息类型：{}，消息id:{},会话id:{}",messageType,messageId,sessionId);
                    throw new BesinessException(ErrorCode.OPERATION_ERROR,"消息保存到数据库失败");
                }
            
                break;
            }
            // PLAN_SOLVE的计划
            case "plan": {
                AgentResponse.Plan p = response.getPlan();
//                if (p != null) {
//                    p = AgentResponse.formatSteps(p);
//                }
                MessagePlan e = MessagePlan.builder()
                        .sessionId(sessionId)
                        .messageId(messageId)
                        .title(p != null ? p.getTitle() : null)
                        .stages(p != null ? JSON.toJSONString(p.getStages()) : null)
                        .steps(p != null ? JSON.toJSONString(p.getSteps()) : null)
                        .stepStatus(p != null ? JSON.toJSONString(p.getStepStatus()) : null)
                        .notes(p != null ? JSON.toJSONString(p.getNotes()) : null)
                        .createdAt(LocalDateTime.now())
                        .build();
                try {
                    messagePlanService.save(e);
                    log.info("plan消息成功入库");
                } catch (Exception ex) {
                    log.error("plan消息保存失败，失败的消息类型：{}，消息id:{},会话id:{}",messageType,messageId,sessionId);
                    throw new BesinessException(ErrorCode.OPERATION_ERROR,"消息保存到数据库失败");
                }

                break;
            }
            // PLAN_SOLVE的计划
            case "task": {
                MessageTask e = MessageTask.builder()
                        .sessionId(sessionId)
                        .messageId(messageId)
                        .taskText(response.getTask() != null ? response.getTask() : finalResult)
                        .createdAt(LocalDateTime.now())
                        .build();
                try {
                    messageTaskService.save(e);
                    log.info("task消息成功入库");
                } catch (Exception ex) {
                    log.error("task消息保存失败，失败的消息类型：{}，消息id:{},会话id:{}",messageType,messageId,sessionId);
                    throw new BesinessException(ErrorCode.OPERATION_ERROR,"消息保存到数据库失败");
                }
                 
                break;
            }
            // PLAN_SOLVE的计划总结
            case "task_summary": {
                String fileListJson = response.getResultMap() != null
                        ? JSON.toJSONString(response.getResultMap())
                        : response.getResult();
                MessageTaskSummary e = MessageTaskSummary.builder()
                        .sessionId(sessionId)
                        .messageId(messageId)
                        .taskSummary(response.getTaskSummary())
                        .fileListJson(fileListJson)
                        .createdAt(LocalDateTime.now())
                        .build();
                try {
                    messageTaskSummaryService.save(e);
                    log.info("task_summary消息成功入库");
                } catch (Exception ex) {
                    log.error("task_summary消息保存失败，失败的消息类型：{}，消息id:{},会话id:{}",messageType,messageId,sessionId);
                    throw new BesinessException(ErrorCode.OPERATION_ERROR,"消息保存到数据库失败");
                }
                 
                break;
            }
            // PLAN_SOLVE的工具思考，REACT的初始思考
            case "tool_thought": {
                MessageToolThought e = MessageToolThought.builder()
                        .sessionId(sessionId)
                        .messageId(messageId)
                        .thoughtText(response.getToolThought())
                        .createdAt(LocalDateTime.now())
                        .build();
                messageToolThoughtService.save(e);
                 
                break;
            }
            case "skill": {
                AgentResponse.ToolResult sktr = response.getToolResult();
                String skillParam = (sktr != null && sktr.getToolParam() != null)
                        ? JSON.toJSONString(sktr.getToolParam())
                        : null;
                String skillKey = null;
                String skillRef = null;
                String action = "activated"; // 默认：读 SKILL.md
                java.util.Map<String, Object> skillResultMap = new java.util.LinkedHashMap<>();
                if (response.getResultMap() != null) {
                    skillResultMap.putAll(response.getResultMap());
                }
                if (sktr != null && sktr.getToolParam() instanceof java.util.Map) {
                    @SuppressWarnings("unchecked")
                    java.util.Map<String, Object> paramMap = (java.util.Map<String, Object>) sktr.getToolParam();
                    Object skillNameParam = paramMap.get("skill_name");
                    Object skillKeyParam = paramMap.get("skill_key");
                    Object relPathParam = paramMap.get("relative_path");
                    if (skillNameParam != null) {
                        skillKey = skillNameParam.toString();
                        skillResultMap.putIfAbsent("skillName", skillKey);
                    } else if (skillKeyParam != null) {
                        skillKey = skillKeyParam.toString();
                        skillResultMap.putIfAbsent("skillName", skillKey);
                    }
                    // 有 relative_path 表示读的是附属文件（reference），不是 SKILL.md
                    if (relPathParam != null && !String.valueOf(relPathParam).trim().isEmpty()) {
                        action = "read_ref";
                        skillRef = String.valueOf(relPathParam).trim();
                    } else {
                        skillRef = skillKey; // activated 时填 skill 名
                    }
                }
                if (skillKey == null && skillResultMap.get("skillName") != null) {
                    skillKey = String.valueOf(skillResultMap.get("skillName"));
                }
                if (skillKey == null && sktr != null) {
                    skillKey = sktr.getToolName();
                }
                if (sktr != null && StringUtils.isNotBlank(sktr.getToolResult())) {
                    skillResultMap.put("content", sktr.getToolResult());
                }
                MessageSkill ms = MessageSkill.builder()
                        .sessionId(sessionId)
                        .messageId(messageId)
                        .messageType(messageType)
                        .skillKey(skillKey)
                        .action(action)
                        .skillParam(skillParam)
                        .skillRef(skillRef)
                        .resultMap(JSON.toJSONString(skillResultMap))
                        .agentType(request.getAgentType())
                        .createdAt(LocalDateTime.now())
                        .build();
                messageSkillService.save(ms);
                break;
            }
            case "image":
            case "file":
            case "image_ocr":
            case "prompt_opt_tool":
            case "tool_result": {
                // 工具产物持久化到 message_tool 表（skill 已由上方独立处理）
                AgentResponse.ToolResult tr = response.getToolResult();
                MessageTool.MessageToolBuilder toolBuilder = MessageTool.builder()
                        .sessionId(sessionId)
                        .messageId(messageId)
                        .messageType(messageType)
                        .toolName(tr != null ? tr.getToolName() : null)
                        .toolParam(tr != null && tr.getToolParam() != null ? JSON.toJSONString(tr.getToolParam()) : null)
                        .toolResultText(tr != null ? tr.getToolResult() : finalResult)
                        .resultMap(response.getResultMap() != null ? JSON.toJSONString(response.getResultMap()) : null)
                        .imageUrl(response.getImageUrl())
                        .createdAt(LocalDateTime.now());
                applyToolMetadata(toolBuilder, tr, messageType, response.getResultMap());
                messageToolService.save(toolBuilder.build());
                break;
            }
            case "result": {
                // 提取纯文本结果（可能是错误信息，也可能是 taskSummary）
                String resultText = response.getResult();
                MessageResult messageResult = new MessageResult();
                // 提取结构化数据（fileList）
                String fileListJson = null;
                if (response.getResultMap() != null) {
                    // 从 resultMap 中获取 fileList
                    if (response.getResultMap().containsKey("fileList")) {
                        fileListJson = JSON.toJSONString(response.getResultMap().get("fileList"));
                        messageResult.setFileListJson(fileListJson);
                    }
                }
                // 存入其他参数
                messageResult.setMessageId(messageId);
                messageResult.setResultText(resultText);
                messageResult.setCreatedAt(LocalDateTime.now());
                messageResult.setSessionId(sessionId);
                messageResultService.save(messageResult);
                break;
            }
            // 默认存到任务表里面
            default: {
                MessageTask e = MessageTask.builder()
                        .sessionId(sessionId)
                        .messageId(messageId)
                        .taskText(finalResult)
                        .createdAt(LocalDateTime.now())
                        .build();
                log.info("默认存储任务表");
                messageTaskService.save(e);
                 
            }
        }


    }

    @Override
    public void flushConversationLlmTokens(AgentRequest request) {
        String conversationId = request.getAppId();
        String sessionId = request.getSessionId();
        if (StringUtils.isBlank(conversationId) || StringUtils.isBlank(sessionId)) {
            return;
        }
        MessageSession ms = messageSessionService.getById(sessionId);
        if (ms == null) {
            log.debug("{} flush conversation tokens: message_session not found sessionId={}", request.getRequestId(), sessionId);
            return;
        }
        int in = ms.getInputTokens();
        int out = ms.getOutputTokens();
        int tot = ms.getTotalTokens();
        if (in == 0 && out == 0 && tot == 0) {
            return;
        }
        conversationService.addLlmTokens(conversationId, in, out, tot);
        log.info("{} flush conversation tokens: conversationId={} += in:{} out:{} tot:{} (from message_session {})",
                request.getRequestId(), conversationId, in, out, tot, sessionId);
    }

    /**
     * 将 ToolResult / resultMap 中的展示元数据写入 message_tool 独立列，供历史回放使用。
     */
    private void applyToolMetadata(MessageTool.MessageToolBuilder builder,
            AgentResponse.ToolResult tr, String messageType, Map<String, Object> resultMap) {
        String callId = tr != null ? tr.getCallId() : null;
        String toolType = tr != null ? tr.getToolType() : null;
        String displayName = tr != null ? tr.getDisplayName() : null;
        String status = "success";
        String errorMessage = null;

        if (resultMap != null) {
            if (callId == null && resultMap.get("callId") != null) {
                callId = String.valueOf(resultMap.get("callId"));
            }
            if (toolType == null && resultMap.get("toolType") != null) {
                toolType = String.valueOf(resultMap.get("toolType"));
            }
            if (displayName == null && resultMap.get("displayName") != null) {
                displayName = String.valueOf(resultMap.get("displayName"));
            }
            if (resultMap.get("status") != null) {
                status = String.valueOf(resultMap.get("status"));
            }
            if (resultMap.get("errorMessage") != null) {
                errorMessage = String.valueOf(resultMap.get("errorMessage"));
            }
        }
        if (toolType == null) {
            toolType = messageType;
        }
        if (displayName == null && tr != null && StringUtils.isNotBlank(tr.getToolName())) {
            displayName = tr.getToolName();
        }

        builder.callId(callId)
                .toolType(toolType)
                .displayName(displayName)
                .status(status)
                .errorMessage(errorMessage);
    }
}
