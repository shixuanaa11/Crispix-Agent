package com.jd.genie.service.impl;

import com.alibaba.fastjson.JSON;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jd.genie.common.ErrorCode;
import com.jd.genie.agent.stream.enums.AgentSessionRunStatus;
import com.jd.genie.data.Service.ChatMessageService;
import com.jd.genie.data.Service.ConversationService;
import com.jd.genie.data.Service.MessageSessionService;
import com.jd.genie.data.Service.PictureService;
import com.jd.genie.data.entity.Conversation;
import com.jd.genie.data.entity.ConversationContextMetric;
import com.jd.genie.data.entity.MessageSession;
import com.jd.genie.data.mapper.ConversationContextMetricMapper;
import com.jd.genie.data.vo.AppDetailVo;
import com.jd.genie.exception.ThrowUtils;
import com.jd.genie.model.dto.Attachment;
import com.jd.genie.model.dto.ContextBreakdown;
import com.jd.genie.service.AppDetailService;
import com.mybatisflex.core.query.QueryWrapper;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;

/**
 * 项目详情 Service 实现：
 * - 负责拼装 init/query/fileIds/attachments
 * - 推导 initStatus（NOT_STARTED/RUNNING/FINISHED）
 * - 拼装 messages（user 来自 message_session；assistant 来自 message 表）
 */
@Slf4j
@Service
public class AppDetailServiceImpl implements AppDetailService {

    @Autowired
    private PictureService pictureService;

    @Autowired
    private ConversationService conversationService;

    @Autowired
    private MessageSessionService messageSessionService;

    @Autowired
    private ChatMessageService chatMessageService;

    @Autowired
    private ConversationContextMetricMapper contextMetricMapper;

    @Autowired
    private ObjectMapper objectMapper;

    @Override
    public AppDetailVo getProjectDetail(String appId) {
        ThrowUtils.throwIf(StringUtils.isBlank(appId), ErrorCode.PARAMS_ERROR, "appId不能为空");

        Conversation conversation = conversationService.getById(appId);
        ThrowUtils.throwIf(conversation == null, ErrorCode.OPERATION_ERROR, "项目不存在");

        // init: query + fileIds + attachments
        String initQuery = conversation.getInitialQuery();
        List<String> initFileIds = JSON.parseArray(conversation.getInitialImages(), String.class);
        List<String> initToolIds = StringUtils.isBlank(conversation.getInitialToolIds())
                ? null
                : JSON.parseArray(conversation.getInitialToolIds(), String.class);
        List<Attachment>  initAttachments= new ArrayList<>();
        if (initFileIds!=null){
            initAttachments = pictureService.resolveUserAttachmentsByFileIds(initFileIds);
        }
        // 构建初始化的返回参数
        AppDetailVo.InitInfo init = AppDetailVo.InitInfo.builder()
                .query(initQuery)
                .fileIds(initFileIds)
                .toolIds(initToolIds)
                .attachments(initAttachments)
                .build();

        // 初始化状态initStatus: NOT_STARTED | RUNNING | FINISHED
        String initStatus = resolveInitStatus(appId);

        // 查询历史消息记录
        List<AppDetailVo.MessageSegments> messageSegments = chatMessageService.querySegmentsByConversationId(appId);

        // 查询上下文窗口用量快照（与 SSE context_usage 同结构）
        ContextBreakdown contextUsage = buildContextBreakdown(appId);

        return AppDetailVo.builder()
                .appId(appId)
                .title(conversation.getTitle())
                .createdAt(conversation.getCreatedAt())
                .updatedAt(conversation.getUpdatedAt())
                .userId(conversation.getUserId())
                .init(init)
                .initStatus(initStatus)
                .messageSegments(messageSegments)
                .contextUsage(contextUsage)
                .build();
    }



    /**
     * 查询本会话最新轮次的上下文窗口快照，与 SSE {@code context_usage} 同结构。
     *
     * <p>优先级：
     * <ol>
     *   <li>最新 {@code message_session.context_breakdown_json}（轮次快照，v2 写入，最准确）</li>
     *   <li>回退：{@code conversation_context_metric} 最新一条（兼容旧数据）</li>
     * </ol>
     */
    private ContextBreakdown buildContextBreakdown(String conversationId) {
        try {
            // ① 优先从 message_session 读轮次快照（v2 数据源）
            ContextBreakdown fromSession = loadBreakdownFromLatestSession(conversationId);
            if (isValidBreakdown(fromSession)) {
                return fromSession;
            }

            // ② 兼容旧数据：从 conversation_context_metric 读
            return loadBreakdownFromMetric(conversationId);
        } catch (Exception e) {
            log.warn("[AppDetail] 查询 context breakdown 失败 conversationId={}: {}", conversationId, e.getMessage());
            return null;
        }
    }

    /** 从最新 message_session.context_breakdown_json 解析 ContextBreakdown。 */
    private ContextBreakdown loadBreakdownFromLatestSession(String conversationId) {
        MessageSession latestSession = messageSessionService.getOne(
                QueryWrapper.create()
                        .where(MessageSession::getConversationId).eq(conversationId)
                        .and(MessageSession::getContextBreakdownJson).isNotNull()
                        .orderBy(MessageSession::getCreatedAt).desc()
                        .limit(1));
        if (latestSession == null || StringUtils.isBlank(latestSession.getContextBreakdownJson())) {
            return null;
        }
        try {
            ContextBreakdown bd = objectMapper.readValue(latestSession.getContextBreakdownJson(), ContextBreakdown.class);
            log.debug("[AppDetail] 从 message_session 读取轮次快照 conversationId={} modelWindow={} promptTokens={}",
                    conversationId, bd != null ? bd.getModelWindow() : 0, bd != null ? bd.getPromptTokens() : 0);
            return bd;
        } catch (Exception e) {
            log.warn("[AppDetail] message_session.context_breakdown_json 解析失败 sessionId={}: {}",
                    latestSession.getSessionId(), e.getMessage());
            return null;
        }
    }

    /** 兼容旧数据：从 conversation_context_metric 最新一条读取。 */
    private ContextBreakdown loadBreakdownFromMetric(String conversationId) {
        ConversationContextMetric metric = contextMetricMapper.selectOneByQuery(
                QueryWrapper.create()
                        .where(ConversationContextMetric::getConversationId).eq(conversationId)
                        .orderBy(ConversationContextMetric::getId).desc()
                        .limit(1));
        if (metric == null) {
            return null;
        }
        // 优先解析 breakdown_json（含 v2 字段），否则从分列字段组装
        if (StringUtils.isNotBlank(metric.getBreakdownJson())) {
            try {
                ContextBreakdown parsed = objectMapper.readValue(metric.getBreakdownJson(), ContextBreakdown.class);
                if (isValidBreakdown(parsed)) {
                    return parsed;
                }
            } catch (Exception ignored) {
            }
        }
        return buildBreakdownFromMetricColumns(metric);
    }

    private boolean isValidBreakdown(ContextBreakdown bd) {
        // v2 字段有效性优先；兼容旧 totalTokens
        if (bd == null) return false;
        if (bd.getPromptTokens() > 0 && bd.getModelWindow() > 0) return true;
        return bd.getTotalTokens() > 0 && bd.getEffectiveMaxTokens() > 0;
    }

    private ContextBreakdown buildBreakdownFromMetricColumns(ConversationContextMetric metric) {
        int total = metric.getTotalTokens() != null && metric.getTotalTokens() > 0
                ? metric.getTotalTokens() : 1;
        int modelWindow = metric.getMaxInputTokens() != null ? metric.getMaxInputTokens() : 0;

        List<ContextBreakdown.Component> components = new ArrayList<>();
        components.add(component("systemBase", "系统提示", metric.getSystemBaseTokens(), total));
        components.add(component("tools", "工具定义", metric.getToolTokens(), total));
        components.add(component("files", "文件清单", metric.getFilesTokens(), total));
        components.add(component("skill", "技能", metric.getSkillTokens(), total));
        components.add(component("memory", "上下文记忆", metric.getMemoryTokens(), total));
        components.add(component("history", "对话历史", metric.getHistoryTokens(), total));

        double runtimeUsage = metric.getRatio() != null ? metric.getRatio().doubleValue() : 0.0;
        double ctxPercent = modelWindow > 0
                ? Math.round(Math.min((double) total / modelWindow * 100.0, 100.0) * 100.0) / 100.0
                : (metric.getUsagePercent() != null ? metric.getUsagePercent().doubleValue() : 0.0);

        return ContextBreakdown.builder()
                // v2 字段
                .modelWindow(modelWindow)
                .promptTokens(total)
                .contextUsagePercent(ctxPercent)
                .runtimeBudget(metric.getEffectiveMaxTokens() != null ? metric.getEffectiveMaxTokens() : modelWindow)
                .runtimeUsage(runtimeUsage)
                .runtimeUsagePercent(Math.round(runtimeUsage * 100.0 * 100.0) / 100.0)
                .components(components)
                // 兼容字段
                .maxInputTokens(modelWindow)
                .effectiveMaxTokens(metric.getEffectiveMaxTokens() != null ? metric.getEffectiveMaxTokens() : 0)
                .totalTokens(total)
                .ratio(runtimeUsage)
                .usagePercent(ctxPercent)
                .build();
    }

    private ContextBreakdown.Component component(String name, String label, Integer tokens, int total) {
        int safeTokens = tokens != null ? tokens : 0;
        double percent = Math.round(((double) safeTokens / total) * 10000.0) / 100.0;
        return ContextBreakdown.Component.builder()
                .name(name)
                .label(label)
                .tokens(safeTokens)
                .percent(percent)
                .build();
    }

    /**
     * 推导项目 initStatus，以最新 message_session.run_status 为准。
     *
     * @param appId 项目 ID
     * @return NOT_STARTED-尚无消息段；RUNNING-最新段执行中；FINISHED-最新段已结束
     */
    private String resolveInitStatus(String appId) {
        MessageSession latest = messageSessionService.findLatestByConversationId(appId);
        if (latest == null) {
            return "NOT_STARTED";
        }
        AgentSessionRunStatus runStatus = AgentSessionRunStatus.fromCode(latest.getRunStatus());
        if (runStatus.isRunning()) {
            return "RUNNING";
        }
        return "FINISHED";
    }




}


