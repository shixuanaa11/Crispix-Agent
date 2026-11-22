package com.jd.genie.agent.memory.injection;

import com.jd.genie.agent.agent.AgentContext;
import com.jd.genie.agent.memory.dto.OffloadEntry;
import com.jd.genie.agent.memory.injection.dto.InjectionResult;
import com.jd.genie.agent.memory.offload.MmdInjector;
import com.jd.genie.agent.memory.offload.OffloadStorage;
import com.jd.genie.config.GenieConfig;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * 统一上下文注入编排器。
 *
 * 负责把长期记忆系统的各层内容组装成注入块，注入到 Prompt 的占位符中：
 * - Layer 2（稳定层，append 到 system）：用户画像、场景索引、任务状态
 * - Layer 3（动态层，prepend 到 user message）：召回记忆、会话上下文
 *
 * v7 P5 起（全量切换，无灰度）：注入内容全部来自 core 链路，不再读 MySQL 记忆表——
 * 用户画像读 persona.md、场景读 scene_blocks/ 导航、召回走 AutoRecall(FTS)、
 * 会话上下文读 offload jsonl tail。memory-core 的隔离键为 userId（跨会话共享），
 * 匿名用户回退 sessionId，与写入侧保持一致。
 *
 * @author axuan
 * @since 1.0.0
 */
@Slf4j
@Component("contextInjector")
public class ContextInjector {

    /** user_persona 注入块的最大字符数，超出则截断。 */
    private static final int MAX_USER_PROFILE_CHARS = 2000;

    /** 任务状态块来源组件，读取 MMD 画布的 current_task_context */
    @Autowired
    private MmdInjector mmdInjector;

    /** offload jsonl 存储，用于读取会话上下文（工具执行摘要） */
    @Autowired
    private OffloadStorage offloadStorage;

    /** 全局配置，提供 memory 开关、offload agent 名、工具摘要条数等参数 */
    @Autowired
    private GenieConfig genieConfig;

    /** core 记忆链路，负责生成 stable 块与 dynamic 块（召回记忆） */
    @Autowired
    private com.jd.genie.agent.memory.core.CoreMemoryPipeline coreMemoryPipeline;

    /**
     * 构建完整的注入结果。
     *
     * @param agentContext 当前 Agent 上下文，提供 sessionId / conversationId / query / turnIndex 等
     * @param userId       登录用户 ID，作为 memory-core 隔离键；为空时回退 sessionId
     * @return 组装好的五段注入结果（persona / scene / task_state / recalled / session_context）
     */
    public InjectionResult build(AgentContext agentContext, String userId) {
        String sessionId = agentContext.getSessionId();
        String conversationId = StringUtils.defaultIfBlank(agentContext.getConversationId(), sessionId);
        // memory-core 隔离键 = userId（跨会话共享，v7 §1.2）；匿名用户回退 sessionId，与写入侧保持一致
        String coreWorkspaceId = StringUtils.defaultIfBlank(userId, sessionId);
        int turnIndex = agentContext.getTurnIndex();

        log.info("[MemoryV2][ContextInjector] 构建注入块 sessionId={} turnIndex={} userId={}",
                sessionId, turnIndex, userId);

        String userPersona = buildUserProfileText(userId, coreWorkspaceId);
        String scene = buildSceneContent(conversationId, coreWorkspaceId);
        String taskState = buildTaskState(agentContext);
        String recalledMemory = buildRecalledMemoryContent(coreWorkspaceId, agentContext.getQuery());
        String sessionContext = buildSessionContextContent(agentContext);

        log.info("[MemoryV2][ContextInjector] 完成 sessionId={} userPersonaChars={} sceneChars={} taskStateChars={} "
                        + "recalledChars={} sessionContextChars={}",
                sessionId,
                userPersona.length(), scene.length(), taskState.length(),
                recalledMemory.length(), sessionContext.length());

        return InjectionResult.of(userPersona, scene, taskState, recalledMemory, sessionContext);
    }

    /**
     * 构建任务状态块。
     *
     * 内容来源为 MMD 画布的 current_task_context（v7 P2 起，tencent_aligned 全量启用）。
     *
     * @param agentContext 当前 Agent 上下文，提供 sessionId
     * @return 任务状态块的正文；无活跃画布（闲聊/短任务）或记忆未启用时返回空串
     */
    private String buildTaskState(AgentContext agentContext) {
        if (!genieConfig.isMemoryEnabled()) {
            return "";
        }
        String mmdBlock = mmdInjector.buildActiveTaskContext(
                agentContext.getSessionId(), genieConfig.getMemoryOffloadAgentName(), true);
        if (mmdBlock != null && !mmdBlock.isEmpty()) {
            return MemoryInjectionFormat.wrapTaskState(mmdBlock);
        }
        // 无活跃画布（闲聊/短任务）：返回空占位
        return "";
    }

    /**
     * 会话结束时清理 per-session 缓存。
     *
     * Phase 0 起已移除 ThreadLocal 去重逻辑，无需清理，保留方法以维持调用契约。
     */
    public void clear() {
        // Phase 0：已移除 ThreadLocal 去重逻辑，无需清理
    }

    /**
     * 构建可用场景列表（旧版兼容入口）。
     *
     * 已废弃，v5.2 改用 buildSceneContent(String, String)，由 Agent 替换 scene 占位符。
     *
     * @param sessionId 会话 ID
     * @return 完整 scene 块（含外层标签）
     * @deprecated 使用 buildSceneContent(String, String)
     */
    @Deprecated
    public String buildAvailableScenarios(String sessionId) {
        return buildScene(sessionId);
    }

    /**
     * 构建 scene 标签内正文（单参数版）。
     *
     * @param conversationId 会话/对话 ID，同时作为 workspaceId
     * @return scene 正文（不含外层标签）
     */
    public String buildSceneContent(String conversationId) {
        return buildSceneContent(conversationId, conversationId);
    }

    /**
     * 构建 scene 标签内正文。
     *
     * v7 P4 起从 core 链路读取：scene_blocks/ 目录 + scene_index.json 导航，不再读 MySQL scene 表。
     *
     * @param conversationId 会话/对话 ID
     * @param workspaceId    memory-core 隔离键（userId）
     * @return scene 正文（不含外层标签）；workspaceId 为空时返回空串
     */
    public String buildSceneContent(String conversationId, String workspaceId) {
        if (StringUtils.isBlank(workspaceId)) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        MemoryInjectionFormat.appendSubHeading(sb, MemoryInjectionFormat.H_SCENE_GUIDE);
        sb.append("以下为主题场景索引。摘要仅供定位，完整内容须 read_file 按需读取：\n");
        MemoryInjectionFormat.appendSubHeading(sb, MemoryInjectionFormat.H_SCENE_INDEX);

        String stable = coreMemoryPipeline.buildStableBlock(workspaceId);
        String nav = extractSceneNav(stable);
        if (nav.isBlank()) {
            sb.append("（暂无主题场景）\n");
        } else {
            sb.append(nav);
        }
        return sb.toString().trim();
    }

    /**
     * 从 stable 块中提取 scene-navigation 片段。
     *
     * @param stableBlock core 生成的 stable 块全文
     * @return scene-navigation 标签内的正文；未找到或为空时返回空串
     */
    private String extractSceneNav(String stableBlock) {
        if (stableBlock == null) {
            return "";
        }
        int start = stableBlock.indexOf("<scene-navigation>");
        if (start < 0) {
            return "";
        }
        start += "<scene-navigation>".length();
        int end = stableBlock.indexOf("</scene-navigation>", start);
        if (end < 0) {
            end = stableBlock.length();
        }
        return stableBlock.substring(start, end).trim();
    }

    /**
     * 从 stable 块中提取 user-persona 片段。
     *
     * @param stableBlock core 生成的 stable 块全文
     * @return user-persona 标签内的正文；未找到或为空时返回空串
     */
    private String extractPersona(String stableBlock) {
        if (stableBlock == null) {
            return "";
        }
        int start = stableBlock.indexOf("<user-persona>");
        if (start < 0) {
            return "";
        }
        start += "<user-persona>".length();
        int end = stableBlock.indexOf("</user-persona>", start);
        if (end < 0) {
            end = stableBlock.length();
        }
        return stableBlock.substring(start, end).trim();
    }

    /**
     * 构建完整的 scene 块（兼容旧 append 路径）。
     *
     * @param conversationId 会话/对话 ID
     * @return 含外层标签的完整 scene 块；无内容时返回空串
     */
    public String buildScene(String conversationId) {
        String content = buildSceneContent(conversationId);
        if (content.isEmpty()) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        MemoryInjectionFormat.appendTaggedSection(sb, MemoryInjectionFormat.H_SCENE, "scene", content);
        return sb.toString().trim();
    }

    /**
     * 构建召回记忆块正文。
     *
     * v7 P4 起走 AutoRecall(FTS) 从 core 召回，不再读 MySQL 记忆表。
     *
     * @param workspaceId memory-core 隔离键（userId）
     * @param userQuery   当前用户提问，用作召回检索条件
     * @return 召回记忆正文（不含外层标签）；无召回或 workspaceId 为空时返回空串
     */
    private String buildRecalledMemoryContent(String workspaceId, String userQuery) {
        if (StringUtils.isBlank(workspaceId)) {
            return "";
        }
        String recalled = coreMemoryPipeline.buildDynamicBlock(workspaceId, userQuery);
        if (recalled == null || recalled.isBlank()) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        MemoryInjectionFormat.appendSubHeading(sb, MemoryInjectionFormat.H_MEMORY_GUIDE);
        sb.append("以下记忆来自历史对话召回，不代表当前任务进程，仅作参考：\n");
        MemoryInjectionFormat.appendSubHeading(sb, MemoryInjectionFormat.H_MEMORY_ENTRIES);
        sb.append(recalled);
        return sb.toString().trim();
    }

    /**
     * 构建 session_context 块（当前日期 + 工具执行摘要）。
     *
     * @param agentContext 当前 Agent 上下文，提供 dateInfo 与 sessionId
     * @return session_context 正文（不含外层标签）
     */
    private String buildSessionContextContent(AgentContext agentContext) {
        StringBuilder sb = new StringBuilder();
        MemoryInjectionFormat.appendSubHeading(sb, MemoryInjectionFormat.H_DATE);
        sb.append("<date>").append(StringUtils.defaultString(agentContext.getDateInfo())).append("</date>");
        String toolSummaries = loadOffloadSummariesTail(agentContext.getSessionId());
        if (StringUtils.isNotBlank(toolSummaries)) {
            MemoryInjectionFormat.appendSubHeading(sb, MemoryInjectionFormat.H_TOOL_SUMMARIES);
            sb.append("<tool_summaries>\n")
                    .append(toolSummaries)
                    .append("\n</tool_summaries>");
        }
        return sb.toString().trim();
    }

    /**
     * 从 offload jsonl 尾部读取最近 N 条工具摘要。
     *
     * 取倒数顺序，跳过未回写 summary 的条目；读取失败返回空串，不阻塞注入。
     *
     * @param sessionId 会话 ID，用于定位 offload-{sessionId}.jsonl
     * @return 工具摘要文本（每行一条）；无数据或失败时返回空串
     */
    private String loadOffloadSummariesTail(String sessionId) {
        if (StringUtils.isBlank(sessionId)) {
            return "";
        }
        try {
            int limit = Math.max(1, genieConfig.getMemoryToolSummaryMaxCount());
            List<OffloadEntry> entries = offloadStorage.readOffloadEntries(
                    sessionId, genieConfig.getMemoryOffloadAgentName(), sessionId);
            if (entries.isEmpty()) {
                return "";
            }
            StringBuilder sb = new StringBuilder();
            int count = 0;
            for (int i = entries.size() - 1; i >= 0 && count < limit; i--) {
                OffloadEntry entry = entries.get(i);
                if (StringUtils.isBlank(entry.getSummary())) {
                    continue;
                }
                sb.append("- ")
                        .append(StringUtils.defaultIfBlank(entry.getToolName(), "tool"))
                        .append(": ")
                        .append(entry.getSummary().trim())
                        .append("\n");
                count++;
            }
            return sb.toString().trim();
        } catch (Exception e) {
            log.warn("[ContextInjector] 读 offload jsonl tail 失败 sessionId={}: {}", sessionId, e.getMessage());
            return "";
        }
    }

    // ─────────────────────────── 兼容 append 路径（Executor 等） ───────────────────────────

    /**
     * 构建 user-persona 标签内正文（单参数版）。
     *
     * @param userId 用户 ID
     * @return user-persona 正文（不含外层标签）
     */
    public String buildUserProfileText(String userId) {
        return buildUserProfileText(userId, null);
    }

    /**
     * 构建 user-persona 标签内正文。
     *
     * v7 P4 起从 core 链路读取 persona.md（剔除 scene-navigation），不再读 MySQL user_persona 表。
     *
     * @param userId     用户 ID
     * @param workspaceId memory-core 隔离键（userId）；为空时返回空串
     * @return user-persona 正文（不含外层标签）；超出 MAX_USER_PROFILE_CHARS 时截断
     */
    public String buildUserProfileText(String userId, String workspaceId) {
        if (StringUtils.isBlank(workspaceId)) {
            return "";
        }
        String persona = coreMemoryPipeline.buildStableBlock(workspaceId);
        String personaOnly = extractPersona(persona);
        if (personaOnly.isBlank()) {
            return "";
        }
        if (personaOnly.length() > MAX_USER_PROFILE_CHARS) {
            log.warn("[ContextInjector] persona.md 超出 {} 字符，已截断 workspaceId={}", MAX_USER_PROFILE_CHARS, workspaceId);
            return personaOnly.substring(0, MAX_USER_PROFILE_CHARS) + "...";
        }
        return personaOnly;
    }
}