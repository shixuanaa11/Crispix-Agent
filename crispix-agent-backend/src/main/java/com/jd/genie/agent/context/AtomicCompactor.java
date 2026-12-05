package com.jd.genie.agent.context;

import com.alibaba.fastjson.JSON;
import com.jd.genie.agent.agent.AgentContext;
import com.jd.genie.agent.dto.Message;
import com.jd.genie.agent.dto.tool.ToolCall;
import com.jd.genie.agent.enums.RoleType;
import com.jd.genie.agent.llm.LLM;
import com.jd.genie.agent.llm.TokenCounter;
import com.jd.genie.agent.tool.BaseTool;
import com.jd.genie.agent.tool.ToolCollection;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;

/**
 * 原子轮次上下文压缩器（Atomic Turn Compactor）。
 *
 * <p>修复原 {@code ContextCompressionService} 与 {@code OffloadL3Compressor} 的三大硬伤：
 * <ol>
 *   <li><b>全量预算计量</b>：同时计入 System Prompt、Tool Schemas、历史消息与临时尾注，避免预算失真爆窗。</li>
 *   <li><b>原子 Turn 边界切分</b>：按完整 Turn（USER + 成对的 ASSISTANT(tool_calls) 与全部 TOOL 响应）分组，
 *       绝不在 {@code ASSISTANT(tool_calls)} 与 {@code TOOL} 之间硬切，从根源消除 LLM 400 协议错误。</li>
 *   <li><b>无损增量摘要</b>：将上一次压缩生成的结构化摘要完整传入 {@code previous_summary}，不再按 500 字截断，
 *       保证多轮连续压缩不失忆。</li>
 * </ol>
 */
@Slf4j
@Component
public class AtomicCompactor {

    public static final String SUMMARY_MARKER = "【上下文压缩摘要】\n";

    private static final int PER_MESSAGE_CHAR_LIMIT = 800;

    private static final String DEFAULT_COMPACTION_PROMPT =
            "你是一个专业的 AI Agent 上下文压缩器。请基于【已有历史摘要】与【新增对话片段】，输出一份更新后的结构化摘要。\n\n"
                    + "必须严格保留以下 4 个部分（每部分简洁明了，总长度不超过 800 字）：\n"
                    + "1. 【用户目标与约束】：用户原始诉求、风格/尺寸/格式约束、明确的偏好或否定项\n"
                    + "2. 【已完成进展】：已经成功执行的步骤与核心结论\n"
                    + "3. 【关键产物与引用】：所有重要 fileId、图片 URL、Artifact ID（art_xxx）、文件路径与关键参数（严禁丢失）\n"
                    + "4. 【当前待办与报错】：尚未完成的步骤或需要注意的错误原因\n\n"
                    + "【已有历史摘要】：\n{{previous_summary}}\n\n"
                    + "【新增对话片段】：\n{{history}}";

    /**
     * 计算本次发给 LLM 的全量估算 Token 数（System + Tools + History + Ephemeral）。
     */
    public int estimateTotalTokens(TokenCounter counter,
                                   String systemPrompt,
                                   ToolCollection tools,
                                   List<Message> history,
                                   String ephemeralTail) {
        if (counter == null) {
            return 0;
        }
        int total = 0;
        if (StringUtils.isNotBlank(systemPrompt)) {
            total += counter.countText(systemPrompt);
        }
        if (tools != null && tools.getToolMap() != null) {
            for (BaseTool tool : tools.getToolMap().values()) {
                if (tool == null) {
                    continue;
                }
                total += counter.countText(StringUtils.defaultString(tool.getName()));
                total += counter.countText(StringUtils.defaultString(tool.getDescription()));
                try {
                    if (tool.toParams() != null) {
                        total += counter.countText(JSON.toJSONString(tool.toParams()));
                    }
                } catch (Exception ignored) {
                    // ignore serialization hiccup during estimation
                }
            }
        }
        if (history != null && !history.isEmpty()) {
            total += counter.countMessages(history);
        }
        if (StringUtils.isNotBlank(ephemeralTail)) {
            total += counter.countText(ephemeralTail);
        }
        return total;
    }

    /**
     * 判断全量 Token 是否超过压缩阈值。
     */
    public boolean shouldCompact(TokenCounter counter,
                                 String systemPrompt,
                                 ToolCollection tools,
                                 List<Message> history,
                                 String ephemeralTail,
                                 int maxInputTokens,
                                 double threshold) {
        if (maxInputTokens <= 0 || history == null || history.isEmpty()) {
            return false;
        }
        int totalTokens = estimateTotalTokens(counter, systemPrompt, tools, history, ephemeralTail);
        return totalTokens >= (int) (maxInputTokens * threshold);
    }

    /**
     * 执行原子 Turn 边界压缩，返回新的干净消息列表（绝不原地修改入参消息对象）。
     */
    public List<Message> compact(List<Message> messages,
                                 LLM llm,
                                 AgentContext context,
                                 int keepRecentTurns,
                                 String customPrompt) {
        if (messages == null || messages.isEmpty()) {
            return Collections.emptyList();
        }

        // 1. 过滤 ephemeral，提取已存在的历史摘要与原始消息
        String previousSummary = "";
        List<Message> cleanMessages = new ArrayList<>();
        for (Message msg : messages) {
            if (msg == null || msg.isEphemeral()) {
                continue;
            }
            if (isSummaryMessage(msg)) {
                previousSummary = stripSummaryMarker(msg.getContent());
                continue;
            }
            cleanMessages.add(msg);
        }

        // 2. 按原子 Turn 分组，保证 ASSISTANT(tool_calls) 与其所有 TOOL 响应永不被拆开
        List<List<Message>> atomicGroups = groupIntoAtomicTurns(cleanMessages);
        int safeKeep = Math.max(1, keepRecentTurns);

        // 至少要有：1 个锚点组 + 1 个可压缩中间组 + safeKeep 个近期保留组
        if (atomicGroups.size() <= safeKeep + 1) {
            return sanitizeToolSequence(cleanMessages);
        }

        // 锚点：仅当首组是纯 USER 开场且非工具链时，单独保留首条 USER 原始诉求；否则全部参与增量摘要
        int middleStartGroup = 0;
        Message anchorUser = null;
        List<Message> firstGroup = atomicGroups.get(0);
        if (!firstGroup.isEmpty() && firstGroup.get(0).getRole() == RoleType.USER && atomicGroups.size() > safeKeep + 2) {
            anchorUser = firstGroup.get(0);
            // 首组里除首条 USER 外的剩余消息放入待压缩区
            if (firstGroup.size() > 1) {
                List<Message> remainder = new ArrayList<>(firstGroup.subList(1, firstGroup.size()));
                atomicGroups.set(0, remainder);
                middleStartGroup = 0;
            } else {
                middleStartGroup = 1;
            }
        }

        int recentStartGroup = atomicGroups.size() - safeKeep;
        if (recentStartGroup <= middleStartGroup) {
            return sanitizeToolSequence(cleanMessages);
        }

        List<Message> toSummarize = new ArrayList<>();
        for (int g = middleStartGroup; g < recentStartGroup; g++) {
            toSummarize.addAll(atomicGroups.get(g));
        }

        List<Message> recentMessages = new ArrayList<>();
        for (int g = recentStartGroup; g < atomicGroups.size(); g++) {
            recentMessages.addAll(atomicGroups.get(g));
        }

        String mergedSummary = generateIncrementalSummary(previousSummary, toSummarize, llm, context, customPrompt);

        List<Message> compacted = new ArrayList<>();
        if (anchorUser != null) {
            compacted.add(anchorUser);
        }
        compacted.add(Message.assistantMessage(mergedSummary, null));
        compacted.addAll(recentMessages);

        List<Message> safeResult = sanitizeToolSequence(compacted);
        log.info("[AtomicCompactor] requestId={} compacted {} -> {} messages (summarizedGroups={}, keptGroups={})",
                context != null ? context.getRequestId() : "?",
                messages.size(), safeResult.size(), recentStartGroup - middleStartGroup, safeKeep);
        return safeResult;
    }

    /**
     * 将消息列表按原子语义分组：
     * - 遇到 USER 消息开启新组；
     * - 遇到 ASSISTANT(tool_calls) 与其后所有连续 TOOL 消息强绑定在同一组内。
     */
    List<List<Message>> groupIntoAtomicTurns(List<Message> messages) {
        List<List<Message>> groups = new ArrayList<>();
        List<Message> current = new ArrayList<>();

        for (Message msg : messages) {
            if (msg == null) {
                continue;
            }
            if (msg.getRole() == RoleType.USER && !current.isEmpty()) {
                groups.add(current);
                current = new ArrayList<>();
            }
            current.add(msg);
        }
        if (!current.isEmpty()) {
            groups.add(current);
        }
        return groups;
    }

    /**
     * 协议级安全校验：移除任何失去前置 ASSISTANT(tool_calls) 的悬空 TOOL 消息，
     * 保证发给 OpenAI / DeepSeek / Qwen / Anthropic 不会触发 HTTP 400。
     */
    public List<Message> sanitizeToolSequence(List<Message> messages) {
        if (messages == null || messages.isEmpty()) {
            return Collections.emptyList();
        }
        List<Message> sanitized = new ArrayList<>(messages.size());
        Set<String> activeToolCallIds = new HashSet<>();

        for (Message msg : messages) {
            if (msg == null) {
                continue;
            }
            if (msg.getRole() == RoleType.ASSISTANT) {
                activeToolCallIds.clear();
                if (msg.getToolCalls() != null) {
                    for (ToolCall tc : msg.getToolCalls()) {
                        if (tc != null && StringUtils.isNotBlank(tc.getId())) {
                            activeToolCallIds.add(tc.getId());
                        }
                    }
                }
                sanitized.add(msg);
            } else if (msg.getRole() == RoleType.TOOL) {
                if (StringUtils.isNotBlank(msg.getToolCallId()) && activeToolCallIds.contains(msg.getToolCallId())) {
                    sanitized.add(msg);
                } else {
                    log.warn("[AtomicCompactor] Dropped orphan TOOL message toolCallId={}", msg.getToolCallId());
                }
            } else {
                activeToolCallIds.clear();
                sanitized.add(msg);
            }
        }
        return sanitized;
    }

    private String generateIncrementalSummary(String previousSummary,
                                              List<Message> toSummarize,
                                              LLM llm,
                                              AgentContext context,
                                              String customPrompt) {
        String historyText = buildHistoryText(toSummarize);
        String prevText = StringUtils.isBlank(previousSummary) ? "（无）" : previousSummary;
        String template = StringUtils.isNotBlank(customPrompt) ? customPrompt : DEFAULT_COMPACTION_PROMPT;
        String prompt = template
                .replace("{{previous_summary}}", prevText)
                .replace("{{history}}", historyText);

        if (llm != null) {
            try {
                CompletableFuture<LLM.OpenAIResponse> future = llm.ask(
                        context,
                        Collections.singletonList(Message.userMessage(prompt, null)),
                        Collections.emptyList(),
                        false,
                        0.01
                );
                LLM.OpenAIResponse response = future.get();
                if (response != null && StringUtils.isNotBlank(response.getContent())) {
                    return SUMMARY_MARKER + response.getContent().trim();
                }
            } catch (Exception e) {
                log.warn("[AtomicCompactor] LLM compaction failed, falling back to deterministic summary: {}",
                        e.getMessage());
            }
        }
        return buildFallbackSummary(previousSummary, toSummarize);
    }

    private String buildHistoryText(List<Message> messages) {
        StringBuilder sb = new StringBuilder();
        for (Message msg : messages) {
            String role = msg.getRole() != null ? msg.getRole().getValue() : "unknown";
            String content = StringUtils.defaultString(msg.getContent());
            if (content.length() > PER_MESSAGE_CHAR_LIMIT) {
                content = content.substring(0, PER_MESSAGE_CHAR_LIMIT) + "...[截断]";
            }
            sb.append(role).append(": ").append(content).append("\n");
        }
        return sb.toString();
    }

    private String buildFallbackSummary(String previousSummary, List<Message> messages) {
        StringBuilder sb = new StringBuilder(SUMMARY_MARKER);
        if (StringUtils.isNotBlank(previousSummary)) {
            sb.append(previousSummary.trim()).append("\n");
        }
        for (Message msg : messages) {
            if (msg.getRole() == RoleType.ASSISTANT && StringUtils.isNotBlank(msg.getContent())) {
                String c = msg.getContent().trim();
                if (c.length() > 240) {
                    c = c.substring(0, 240) + "...";
                }
                sb.append("• ").append(c).append("\n");
            }
        }
        return sb.toString().trim();
    }

    public static boolean isSummaryMessage(Message msg) {
        return msg != null && msg.getContent() != null && msg.getContent().startsWith(SUMMARY_MARKER);
    }

    private String stripSummaryMarker(String content) {
        if (content == null) {
            return "";
        }
        return content.startsWith(SUMMARY_MARKER)
                ? content.substring(SUMMARY_MARKER.length()).trim()
                : content.trim();
    }
}
