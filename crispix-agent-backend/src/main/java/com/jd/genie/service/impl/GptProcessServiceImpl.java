package com.jd.genie.service.impl;

import com.alibaba.fastjson.JSON;
import com.jd.genie.agent.stream.AgentStreamEventAppender;
import com.jd.genie.agent.stream.MessageSessionRunCoordinator;
import com.jd.genie.common.ErrorCode;
import com.jd.genie.config.AuthProperties;
import com.jd.genie.data.Service.ConversationService;
import com.jd.genie.data.Service.MessageSessionService;
import com.jd.genie.data.Service.PictureService;
import com.jd.genie.data.entity.Conversation;
import com.jd.genie.data.entity.MessageSession;
import com.jd.genie.exception.BusinessException;
import com.jd.genie.exception.ThrowUtils;
import com.jd.genie.model.req.GptQueryReq;
import com.jd.genie.model.response.GptProcessResult;
import com.jd.genie.service.IGptProcessService;
import com.jd.genie.service.IMultiAgentService;
import com.jd.genie.util.ChateiUtils;
import com.jd.genie.util.SseUtil;
import jakarta.servlet.http.HttpServletRequest;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.util.CollectionUtils;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.time.LocalDateTime;
import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * 智能体处理服务实现类
 * 负责处理智能体请求的入口逻辑，包括请求预处理、会话管理和SSE连接建立
 */
@Slf4j
@Service
public class GptProcessServiceImpl implements IGptProcessService {

    /** SSE连接超时时间：10分钟（适配 Plan-Solve 多步生图长任务） */
    private static final long SSE_TIMEOUT_MINUTES = 10;
    
    /** 默认用户标识 */
    private static final String DEFAULT_USER = "genie";
    
    /** Agent类型：REACT模式 */
    private static final int AGENT_TYPE_REACT = 5;
    
    /** Agent类型：PLAN_SOLVE模式 */
    private static final int AGENT_TYPE_PLAN_SOLVE = 3;

    @Autowired
    private IMultiAgentService multiAgentService;
    
    @Autowired
    private MessageSessionService messageSessionService;
    
    @Autowired
    private ConversationService conversationService;

    @Autowired
    private AuthProperties authProperties;
    
    @Autowired
    private PictureService pictureService;

    @Autowired
    private MessageSessionRunCoordinator messageSessionRunCoordinator;

    @Autowired
    private AgentStreamEventAppender agentStreamEventAppender;

    @Override
    public SseEmitter queryMultiAgentIncrStream(GptQueryReq req, HttpServletRequest request) {
        // 1. 预处理请求参数
        initializeRequest(req, request);
        
        // 2. 校验项目是否存在
        String appId = req.getAppId();
        ThrowUtils.throwIf(StringUtils.isBlank(appId), ErrorCode.PARAMS_ERROR, "项目ID不能为空");
        Conversation conversation = conversationService.getById(appId);
        ThrowUtils.throwIf(conversation == null, ErrorCode.OPERATION_ERROR, "项目不存在");

        // 2.1 同项目不允许并行 RUNNING（防止回页重发导致双 Agent）
        messageSessionRunCoordinator.assertConversationIdle(appId);

        // 3. 判断是否为该项目的首条消息
        boolean isFirstMessage = !messageSessionService.existsByConversationId(appId);
        
        // 4. 首条消息需要从项目表获取初始问题和智能体模式和附件
        if (isFirstMessage) {
            req.setQuery(conversation.getInitialQuery());
            req.setDeepThink(conversation.getInitialDeepthink());
            // 解构fileId JSON数组
            req.setFileId(JSON.parseArray(conversation.getInitialImages(), String.class));
            // 首轮：如果请求未显式传 toolIds，则使用项目创建时保存的默认工具列表
            if (CollectionUtils.isEmpty(req.getToolIds())
                    && StringUtils.isNotBlank(conversation.getInitialToolIds())) {
                req.setToolIds(JSON.parseArray(conversation.getInitialToolIds(), String.class));
            }
            // 首轮：如果请求未显式传 skillIds，则继承项目创建时保存的默认 skill 列表
            if (CollectionUtils.isEmpty(req.getSkillIds())
                    && StringUtils.isNotBlank(conversation.getInitialSkill())) {
                req.setSkillIds(JSON.parseArray(conversation.getInitialSkill(), String.class));
            }
        }

        // 5. 创建并保存消息会话记录
        MessageSession messageSession = createAndSaveMessageSession(req, conversation, isFirstMessage);
        log.info("MessageSession created - sessionId: {}, isFirstMessage: {}", 
                messageSession.getSessionId(), isFirstMessage);

        // 6. 建立SSE连接并启动智能体处理
        long timeoutMillis = TimeUnit.MINUTES.toMillis(SSE_TIMEOUT_MINUTES);
        SseEmitter emitter = SseUtil.build(timeoutMillis, req.getTraceId());

        agentStreamEventAppender.resetSessionSeq(req.getSessionId());
        messageSessionRunCoordinator.markStarted(req.getSessionId(), req.getTraceId());

        try {
            GptProcessResult turnStarted = agentStreamEventAppender.buildTurnStarted(
                    req.getSessionId(), req.getTraceId());
            emitter.send(turnStarted);
        } catch (Exception e) {
            log.warn("turn_started SSE send failed sessionId={}: {}", req.getSessionId(), e.getMessage());
        }

        multiAgentService.searchForAgentRequest(req, emitter);
        
        log.info("SSE connection established - traceId: {}", req.getTraceId());
        return emitter;
    }

    /**
     * 初始化请求参数
     * 设置默认值和生成追踪ID
     */
    private void initializeRequest(GptQueryReq req, HttpServletRequest request) {
        // 从请求中获取登录用户的userId（由AuthInterceptor设置）
        String userId = (String) request.getAttribute("userId");
        if (userId == null || userId.isEmpty()) {
            if (authProperties.isOpensource()) {
                userId = authProperties.getOpensourceUserId();
            } else {
                log.warn("无法获取登录用户ID");
                throw new BusinessException(ErrorCode.NO_LOGIN, "获取不到登录用户");
            }
        }
        req.setUser(userId);
        req.setDeepThink(req.getDeepThink() == null ? 0 : req.getDeepThink());
        req.setTraceId(ChateiUtils.getRequestId(req));
    }

    /**
     * 创建并保存MessageSession记录
     *
     * @param req            请求参数
     * @param conversation   项目信息
     * @param isFirstMessage 是否为首条消息
     * @return 保存后的MessageSession对象
     */
    private MessageSession createAndSaveMessageSession(GptQueryReq req, Conversation conversation, boolean isFirstMessage) {
        // 获取附件
        String attachments = resolveAttachments(req, conversation, isFirstMessage);
        // 序列化本条消息勾选的 skill（可为空）
        String skillJson = (req.getSkillIds() != null && !req.getSkillIds().isEmpty())
                ? JSON.toJSONString(req.getSkillIds())
                : null;
        // 构建消息会话对象
        LocalDateTime now = LocalDateTime.now();
        MessageSession messageSession = MessageSession.builder()
                .sessionId(req.getSessionId())
                .conversationId(req.getAppId())
                .userId(req.getUser())
                .userQuery(req.getQuery())
                .attachments(attachments)
                .skill(skillJson)
                .agentType(resolveAgentType(req.getDeepThink()))
                .requestId(req.getTraceId())
                .runStatus(com.jd.genie.agent.stream.enums.AgentSessionRunStatus.RUNNING.code())
                .createdAt(now)
                .updatedAt(now)
                .build();
        
        messageSessionService.save(messageSession);
        log.info("MessageSession saved successfully");
        return messageSession;
    }


    /**
     * 解析附件信息
     * 将fileId列表转换为URL列表的JSON字符串
     *
     * @return 附件URL的JSON字符串，无附件时返回null
     */
    private String resolveAttachments(GptQueryReq req, Conversation conversation, boolean isFirstMessage) {
        List<String> fileIds = extractFileIds(req, conversation, isFirstMessage);
        return convertFileIdsToJson(fileIds);
    }

    /**
     * 提取文件ID列表
     * 首条消息从项目表解析JSON获取，后续消息从请求中获取
     */
    private List<String> extractFileIds(GptQueryReq req, Conversation conversation, boolean isFirstMessage) {
        if (isFirstMessage) {
            // 首条消息：从项目表的initialImages字段解析（存储的是fileId的JSON数组）
            String fileIdsJson = conversation.getInitialImages();
            if (StringUtils.isBlank(fileIdsJson)) {
                return null;
            }
            return JSON.parseArray(fileIdsJson, String.class);
        } else {
            // 后续消息：直接从请求中获取
            return req.getFileId();
        }
    }

    /**
     * 将文件ID列表转换为URL列表的JSON字符串
     *
     * @param fileIds 文件ID列表
     * @return URL列表的JSON字符串，无有效URL时返回null
     */
    /**
     * 将 fileId 列表转换为 JSON 字符串（用于 MessageSession.attachments 存储）
     * 注意：这里存 fileId 而不是 url，避免丢失 fileId 元信息；渲染时再通过 Picture 表解析为 url/name/type/size。
     */
    private String convertFileIdsToJson(List<String> fileIds) {
        if (CollectionUtils.isEmpty(fileIds)) {
            return null;
        }

        return JSON.toJSONString(fileIds);
    }

    /**
     * 解析Agent类型
     * 
     * @param deepThink 深度思考标识（0: REACT模式, 其他: PLAN_SOLVE模式）
     * @return Agent类型代码
     */
    private int resolveAgentType(Integer deepThink) {
        return (deepThink == null || deepThink == 0) ? AGENT_TYPE_REACT : AGENT_TYPE_PLAN_SOLVE;
    }
}
