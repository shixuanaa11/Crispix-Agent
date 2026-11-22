package com.jd.genie.agent.compression;

import com.jd.genie.agent.dto.Message;
import com.jd.genie.agent.enums.RoleType;
import com.jd.genie.config.GenieConfig;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.List;

/**
 * Observation Masking 服务：对 message history 中较早的、冗长的工具输出做选择性折叠，
 * 替换为紧凑引用，释放被工具输出占据的 token（典型 agent 轨迹中工具输出占 80%+）。
 *
 * <p>设计依据 Skill {@code context-optimization}：
 * <ul>
 *   <li><b>永不 mask</b>：最近 N 条消息（活跃推理链）、调试中的错误输出</li>
 *   <li><b>mask</b>：更早的、超长的、要点已被后续对话消化的工具输出</li>
 *   <li>保持可读性：折叠后保留前若干字符作为关键摘要</li>
 * </ul>
 *
 * <p>与 {@code ContextCompressionService} 的分工：masking 先于 compaction —— 先用低风险方式
 * 去掉低价值 bulk，仍超阈值时再由压缩服务对剩余历史做摘要。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ObservationMaskingService {

    /** 已折叠标记前缀，避免重复 mask */
    private static final String MASK_PREFIX = "[工具输出已折叠";
    private static final String MASK_TEMPLATE = MASK_PREFIX + " | 关键: %s | 完整内容见历史记录]";

    /** 调试态关键词：最近消息含这些词时，暂停 masking 以保留排错所需的错误细节 */
    private static final String[] DEBUG_KEYWORDS = {"error", "exception", "失败", "报错", "traceback", "stack"};

    private final GenieConfig genieConfig;

    /**
     * 原地折叠 messages 中较早的冗长工具输出。
     *
     * @param messages Agent 运行时 message history（会被原地修改）
     * @return 实际折叠的消息条数
     */
    public int maskObservations(List<Message> messages) {
        if (!genieConfig.isObservationMaskEnabled() || messages == null) {
            return 0;
        }
        int keepRecent = genieConfig.getObservationMaskKeepRecentMessages();
        int maxChars = genieConfig.getObservationMaskMaxObsChars();
        int summaryChars = genieConfig.getObservationMaskSummaryChars();

        int total = messages.size();
        if (total <= keepRecent) {
            return 0;
        }

        // 调试态保护：若最近 keepRecent 条里有错误信号，本轮不 mask（保留排错上下文）
        if (recentHasDebugSignal(messages, keepRecent)) {
            return 0;
        }

        int maskBefore = total - keepRecent;
        int masked = 0;
        for (int i = 0; i < maskBefore; i++) {
            Message m = messages.get(i);
            if (m == null || m.getRole() != RoleType.TOOL) {
                continue;
            }
            String content = m.getContent();
            if (content == null || content.length() <= maxChars) {
                continue;
            }
            if (content.startsWith(MASK_PREFIX)) {
                continue;
            }
            String key = content.length() > summaryChars
                    ? content.substring(0, summaryChars) + "…" : content;
            key = key.replaceAll("\\s+", " ").trim();
            m.setContent(String.format(MASK_TEMPLATE, key));
            masked++;
        }
        if (masked > 0) {
            log.info("[ObservationMasking] masked {} tool observations (total messages={})", masked, total);
        }
        return masked;
    }

    private boolean recentHasDebugSignal(List<Message> messages, int keepRecent) {
        int from = Math.max(0, messages.size() - keepRecent);
        for (int i = from; i < messages.size(); i++) {
            Message m = messages.get(i);
            if (m == null || m.getContent() == null) {
                continue;
            }
            String lower = m.getContent().toLowerCase();
            for (String kw : DEBUG_KEYWORDS) {
                if (lower.contains(kw)) {
                    return true;
                }
            }
        }
        return false;
    }
}
