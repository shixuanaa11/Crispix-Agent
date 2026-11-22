package com.jd.genie.agent.compression;

import com.jd.genie.agent.agent.AgentContext;
import com.jd.genie.agent.dto.Message;
import com.jd.genie.agent.enums.RoleType;
import com.jd.genie.agent.llm.LLM;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CompletableFuture;

/**
 * 上下文滑动窗口压缩服务（Anchored Iterative Summarization）
 *
 * <p>压缩策略：
 * <ol>
 *   <li><b>锚点保留</b>：始终保留 Memory 中第一条 USER 消息（原始任务描述）。</li>
 *   <li><b>近期窗口保留</b>：保留最近 {@code keepRecentRounds} 轮（每轮约 3 条：
 *       USER-nextStep / ASSISTANT-toolCalls / TOOL-result）的原始消息。</li>
 *   <li><b>中间部分压缩</b>：对锚点和近期窗口之间的历史调用 LLM 生成结构化摘要；
 *       LLM 调用失败时自动降级为规则拼接的文字摘要。</li>
 * </ol>
 *
 * <p>压缩后 Memory 结构：
 * <pre>
 * [0] USER  原始任务（锚点，不变）
 * [1] USER  【历史进展摘要】…（压缩生成）
 * [2..] …   最近 keepRecentRounds 轮的原始消息
 * </pre>
 */
@Slf4j
@Component
public class ContextCompressionService {

    /** 摘要消息的前缀标记，便于识别和调试 */
    public static final String SUMMARY_MARKER = "【历史进展摘要】\n";

    /**
     * 默认压缩提示词模板（{{history}} 占位符由运行时替换）。
     */
    private static final String DEFAULT_COMPRESSION_PROMPT =
            "你是一个专业的对话压缩助手。请将以下AI助手与工具的对话历史压缩为简洁的结构化摘要。\n\n"
            + "要求：\n"
            + "1. 保留所有关键任务进展、执行决策和工具调用结果\n"
            + "2. 保留重要的文件名、URL、数据和错误信息\n"
            + "3. 省略冗余的推理过程和重复内容\n"
            + "4. 以要点列表（「•」）呈现，每条要点不超过 80 字\n"
            + "5. 不要添加主观评价或多余说明\n\n"
            + "对话历史：\n{{history}}";

    /**
     * 每条历史消息在拼接时的最大字符数，防止摘要请求本身超长。
     */
    private static final int MSG_TEXT_LIMIT = 500;

    // -------------------------------------------------------------------------
    // 公开 API
    // -------------------------------------------------------------------------

    /**
     * 对消息列表执行滑动窗口压缩，返回压缩后的新列表。
     *
     * @param messages            当前 Memory 中的全部消息
     * @param llm                 用于生成摘要的 LLM 实例（当前 Agent 的 LLM）
     * @param context             Agent 运行上下文（传给 LLM.ask()）
     * @param keepRecentRounds    近期保留轮数（每轮 ≈ 3 条消息）
     * @param compressionPrompt   自定义压缩提示词（为空时使用内置默认值）
     * @return 压缩后的消息列表；若无需压缩则返回原列表
     */
    public List<Message> compress(
            List<Message> messages,
            LLM llm,
            AgentContext context,
            int keepRecentRounds,
            String compressionPrompt) {

        if (messages == null) {
            return Collections.emptyList();
        }

        // 近期窗口按 每轮 3 条（USER/ASSISTANT/TOOL）估算
        int recentCount = keepRecentRounds * 3;

        // 消息数量不足时无需压缩（锚点 + 至少 1 条中间消息 + 近期窗口）
        if (messages.size() <= recentCount + 2) {
            return messages;
        }

        int splitIndex = messages.size() - recentCount;
        // splitIndex 必须 > 1，才能有中间消息可以压缩
        if (splitIndex <= 1) {
            return messages;
        }

        Message anchor = messages.get(0);
        List<Message> middleMessages = new ArrayList<>(messages.subList(1, splitIndex));
        List<Message> recentMessages = new ArrayList<>(messages.subList(splitIndex, messages.size()));

        String summaryContent = generateSummary(middleMessages, llm, context, compressionPrompt);

        List<Message> compressed = new ArrayList<>(2 + recentMessages.size());
        compressed.add(anchor);
        compressed.add(Message.userMessage(summaryContent, null));
        compressed.addAll(recentMessages);

        log.info("[ContextCompression] requestId={} compressed: {} -> {} messages (middle={} summarized)",
                context != null ? context.getRequestId() : "?",
                messages.size(), compressed.size(), middleMessages.size());
        return compressed;
    }

    // -------------------------------------------------------------------------
    // 私有实现
    // -------------------------------------------------------------------------

    /**
     * 调用 LLM 生成摘要；失败时降级为规则提取。
     */
    private String generateSummary(
            List<Message> middleMessages,
            LLM llm,
            AgentContext context,
            String compressionPrompt) {

        String historyText = buildHistoryText(middleMessages);
        String prompt = resolvePrompt(compressionPrompt).replace("{{history}}", historyText);

        try {
            CompletableFuture<LLM.OpenAIResponse> future = llm.ask(
                    context,
                    Collections.singletonList(Message.userMessage(prompt, null)),
                    Collections.emptyList(),
                    false,
                    0.01
            );
            LLM.OpenAIResponse response = future.get();
            if (response != null && response.getContent() != null && !response.getContent().isBlank()) {
                return SUMMARY_MARKER + response.getContent();
            }
        } catch (Exception e) {
            log.warn("[ContextCompression] LLM summary call failed, falling back to rule-based: {}", e.getMessage());
        }

        return buildFallbackSummary(middleMessages);
    }

    /**
     * 将中间消息列表拼接为可读文本（供 LLM 摘要）。
     */
    private String buildHistoryText(List<Message> messages) {
        StringBuilder sb = new StringBuilder();
        for (Message msg : messages) {
            String role = msg.getRole() != null ? msg.getRole().getValue() : "unknown";
            String content = msg.getContent() != null ? msg.getContent() : "";
            if (content.length() > MSG_TEXT_LIMIT) {
                content = content.substring(0, MSG_TEXT_LIMIT) + "...[截断]";
            }
            sb.append(role).append(": ").append(content).append("\n");
        }
        return sb.toString();
    }

    /**
     * 规则降级摘要：仅提取 ASSISTANT 消息中的文本内容。
     */
    private String buildFallbackSummary(List<Message> messages) {
        StringBuilder sb = new StringBuilder(SUMMARY_MARKER);
        sb.append("（自动提取，LLM 摘要调用失败）\n");
        for (Message msg : messages) {
            if (msg.getRole() == RoleType.ASSISTANT
                    && msg.getContent() != null
                    && !msg.getContent().isBlank()) {
                String content = msg.getContent().length() > 200
                        ? msg.getContent().substring(0, 200) + "..."
                        : msg.getContent();
                sb.append("• ").append(content).append("\n");
            }
        }
        return sb.toString();
    }

    private String resolvePrompt(String compressionPrompt) {
        return (compressionPrompt != null && !compressionPrompt.isBlank())
                ? compressionPrompt
                : DEFAULT_COMPRESSION_PROMPT;
    }
}
