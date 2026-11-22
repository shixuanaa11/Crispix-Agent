package com.jd.genie.agent.memory.offload;

import com.jd.genie.agent.dto.Message;
import com.jd.genie.agent.enums.RoleType;
import com.jd.genie.agent.llm.TokenCounter;
import com.jd.genie.agent.memory.dto.OffloadEntry;
import com.jd.genie.config.GenieConfig;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * offload-L3 三级上下文压缩（对齐后端 {@code llm-input-l3.ts} + {@code l3-helpers.ts}）。
 *
 * 职责：messages[] 随轮次增长后，在不丢指针的前提下压缩回守位线以下：
 * - mild（约 50% 窗口）：L1 摘要替换 tool_result 正文（消息还在，token 大降）——
 *   按 offload entry 的 score 从高到低级联替换，至少替换 MILD_CASCADE_MIN_COUNT 条
 * - aggressive（约 85%）：删最旧整条 + 历史 mmd 补偿，方向感不丢
 * - emergency（约 95% 或 stall）：头删 + 尾删 + 截断字符，极端兜底
 *
 * 关键常量：mild 0.5 / aggressive 0.85 / emergency 0.95 / emergencyTarget 0.6；
 * MILD_CASCADE score 10→5；FAST_EST_SAFETY_MARGIN 0.85。
 *
 * 边缘行为（P3 必实现）：QUICK-SKIP（连续 5 次强制精确计数）、orphan tool_use 修复（悬空 block strip）、
 * user 消息保护（遇 user stall 强制 emergency）、{@code _mmdContextMessage} / {@code _mmdInjection} 永不删。
 *
 * @author axuan
 * @since 1.0.0
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class OffloadL3Compressor {

    // ---------- Mild 级联替换常量 ----------
    private static final int MILD_CASCADE_MIN_COUNT = 3;   // 最少替换 3 个
    private static final int MILD_CASCADE_INITIAL_SCORE = 10;
    private static final int MILD_CASCADE_FLOOR_SCORE = 5;
    private static final double MILD_SCAN_RATIO = 0.7;     // 扫描前 70% 消息

    // ---------- Emergency 常量 ----------
    /**
     * aggressive 至少保留的消息条数
     */
    private static final int AGGRESSIVE_MIN_KEEP = 2;

    private final OffloadStateManager stateManager;
    private final OffloadStorage offloadStorage;
    private final GenieConfig genieConfig;
    private final TokenCounter tokenCounter = new TokenCounter();

    /**
     * 检查并执行压缩（after_tool_call / before_prompt_build 调用）。
     *
     * @param messages      Agent 运行时的 message history（会被原地修改）
     * @param contextWindow 模型上下文窗口（token）
     * @param workspaceId   会话隔离键（= conversationId/sessionId）
     * @param agentName     offload agent 目录名
     * @return 压缩结果
     */
    public CompressionResult checkAndCompress(List<Message> messages, int contextWindow,
                                              String workspaceId, String agentName) {
        if (messages == null || messages.isEmpty() || contextWindow <= 0) {
            return CompressionResult.noAction();
        }
        OffloadStateManager.L3SessionState state = stateManager.getOrCreate(workspaceId);
        if (state == null) {
            return CompressionResult.noAction();
        }
        if (!state.tryLock()) {
            return CompressionResult.skipped(); // L1 lock：已有压缩在跑
        }
        try {
            return doCheckAndCompress(messages, contextWindow, workspaceId, agentName, state);
        } catch (Exception e) {
            log.warn("[OffloadL3] 压缩失败 sessionId={}: {}", workspaceId, e.getMessage());
            return CompressionResult.noAction();
        } finally {
            state.unlock();
        }
    }

    /**
     * 依据 token 占用分级执行压缩（emergency / aggressive / mild / no_action）。
     *
     * @param messages      Agent 消息历史（会被原地修改），不能为 null
     * @param contextWindow 模型上下文窗口（token），大于 0
     * @param workspaceId   会话隔离键，不能为 null
     * @param agentName     offload agent 目录名，不能为 null
     * @param state         会话压缩状态，不能为 null
     * @return 压缩结果
     */
    private CompressionResult doCheckAndCompress(List<Message> messages, int contextWindow,
                                                 String workspaceId, String agentName,
                                                 OffloadStateManager.L3SessionState state) {
        double mildThreshold = genieConfig.getMemoryOffloadL3MildThreshold();
        double aggressiveThreshold = genieConfig.getMemoryOffloadL3AggressiveThreshold();
        double emergencyThreshold = genieConfig.getMemoryOffloadL3EmergencyThreshold();
        double emergencyTarget = genieConfig.getMemoryOffloadL3EmergencyTarget();
        double fastSkipRatio = genieConfig.getMemoryOffloadL3FastSkipRatio();

        // ---------- fast-path：heuristic 估算 + 消息未变 → 快速跳过 ----------
        String fingerprint = fingerprint(messages);
        boolean unchanged = fingerprint.equals(state.getLastFingerprint());
        int estimatedTokens = fastHeuristicEstimate(messages);
        if (unchanged && estimatedTokens < contextWindow * fastSkipRatio) {
            // QUICK-SKIP：连续 skip 达阈值后强制一次精确计数，防止估算长期失准
            int quickSkip = state.getQuickSkipCount() + 1;
            state.setQuickSkipCount(quickSkip);
            if (quickSkip < OffloadStateManager.QUICK_SKIP_THRESHOLD) {
                return CompressionResult.skipped();
            }
            state.setQuickSkipCount(0);
        } else {
            state.setQuickSkipCount(0);
        }
        state.setLastFingerprint(fingerprint);

        // ---------- 精确 token 计算 ----------
        int workingTokens = tokenCounter.countMessages(messages);
        state.setLastPreciseTokens(workingTokens);
        int emergencyThresholdTokens = (int) (contextWindow * emergencyThreshold);
        int aggressiveThresholdTokens = (int) (contextWindow * aggressiveThreshold);
        int mildThresholdTokens = (int) (contextWindow * mildThreshold);

        CompressionResult result;
        if (workingTokens >= emergencyThresholdTokens || shouldForceEmergency(state, messages)) {
            result = emergencyCompress(messages, (int) (contextWindow * emergencyTarget));
        } else if (workingTokens >= aggressiveThresholdTokens) {
            result = aggressiveCompress(messages, workspaceId, agentName, state);
        } else if (workingTokens >= mildThresholdTokens) {
            result = compressByScoreCascade(messages, workspaceId, agentName, state);
        } else {
            result = CompressionResult.noAction();
        }

        // stall 计数：aggressive/emergency 无进展则升级
        if (result.isStalled()) {
            state.setStallCount(state.getStallCount() + 1);
        } else {
            state.setStallCount(0);
        }
        state.setLastLevel(result.getLevel());
        log.info("[OffloadL3] sessionId={} tokens={} window={} level={} replaced={} stalled={}",
                workspaceId, workingTokens, contextWindow, result.getLevel(),
                result.getReplacedCount(), result.isStalled());
        return result;
    }

    /**
     * user 消息保护：若最近 2 条内无 USER 消息且处于 stall 状态 → 强制 emergency。
     *
     * @param state    会话压缩状态，不能为 null
     * @param messages Agent 消息列表，不能为 null
     * @return 需要强制 emergency 时返回 true
     */
    private boolean shouldForceEmergency(OffloadStateManager.L3SessionState state, List<Message> messages) {
        if (state.getStallCount() < 2) {
            return false;
        }
        for (int i = Math.max(0, messages.size() - 2); i < messages.size(); i++) {
            if (messages.get(i) != null && messages.get(i).getRole() == RoleType.USER) {
                return false;
            }
        }
        return true;
    }

    // ---------- Mild：score 级联替换 ----------

    /**
     * 用 offload jsonl 中的 L1 摘要替换 tool_result 正文（mild）。
     */
    private CompressionResult compressByScoreCascade(List<Message> messages, String workspaceId,
                                                     String agentName, OffloadStateManager.L3SessionState state) {
        Map<String, OffloadEntry> offloadMap = buildOffloadMap(workspaceId, agentName);
        if (offloadMap.isEmpty()) {
            return CompressionResult.noAction();
        }

        // ---------- 阶段 1：扫描候选（前 70%） ----------
        int scanEnd = (int) (messages.size() * MILD_SCAN_RATIO);
        List<Candidate> candidates = new ArrayList<>();

        for (int i = 0; i < scanEnd; i++) {
            Message msg = messages.get(i);
            if (msg == null || msg.isOffloaded()) {
                continue;
            }
            if (msg.getRole() == RoleType.TOOL) {
                OffloadEntry entry = offloadMap.get(msg.getToolCallId());
                if (entry != null && StringUtils.isNotBlank(entry.getSummary())) {
                    candidates.add(new Candidate(i, msg.getToolCallId(), entry));
                }
            }
            // 注：assistant tool_use 消息不参与替换——Crispix LLM.formatMessages 对带 toolCalls 的
            // assistant 消息走 tool_calls 分支（忽略 content），清空 tool_calls 只留摘要会导致协议不合法；
            // 而 token 大头在 TOOL result 上，聚焦替换 tool_result 即可获得 mild 主要收益。
        }

        if (candidates.isEmpty()) {
            return CompressionResult.noAction();
        }

        // ---------- 阶段 2：按 effective score 降序 ----------
        candidates.sort((a, b) -> Integer.compare(b.effectiveScore, a.effectiveScore));

        // ---------- 阶段 3：级联替换（score 从 10 降到 5，至少替换 3 个） ----------
        int replacedCount = 0;
        Set<String> replacedIds = new HashSet<>();

        for (int threshold = MILD_CASCADE_INITIAL_SCORE; threshold >= MILD_CASCADE_FLOOR_SCORE; threshold--) {
            for (Candidate c : candidates) {
                if (c.effectiveScore < threshold) {
                    continue;
                }
                Message msg = messages.get(c.msgIndex);
                if (msg.isOffloaded()) {
                    continue;
                }
                replaceToolResultWithSummary(msg, c.offloadEntry);
                msg.setOffloaded(true);
                replacedCount++;
                replacedIds.add(c.toolCallId);
            }
            if (replacedCount >= MILD_CASCADE_MIN_COUNT) {
                break;
            }
        }

        if (replacedCount == 0) {
            return CompressionResult.noAction();
        }
        return CompressionResult.of(CompressionResult.LEVEL_MILD, replacedCount, false,
                tokenCounter.countMessages(messages));
    }

    /**
     * 用 L1 摘要替换单条 tool_result 消息正文，并标记为已 offload。
     *
     * @param msg   工具结果消息，不能为 null
     * @param entry offload 条目（含摘要），可为 null
     */
    private void replaceToolResultWithSummary(Message msg, OffloadEntry entry) {
        if (entry == null || StringUtils.isBlank(entry.getSummary())) {
            return;
        }
        String summary = buildSummaryText(entry);
        msg.setContent(summary);
        msg.setOffloaded(true);
    }

    /**
     * 组装替换后的 tool_result 摘要文本（含节点、摘要、result_ref 指引）。
     *
     * @param entry offload 条目，不能为 null
     * @return 摘要文本
     */
    private String buildSummaryText(OffloadEntry entry) {
        String node = StringUtils.defaultIfBlank(entry.getNodeId(), "N/A");
        String summary = StringUtils.defaultString(entry.getSummary());
        String ref = StringUtils.defaultString(entry.getResultRef());
        return String.format("[Offloaded Tool Result | node: %s]\nSummary: %s\nresult_ref: %s\n(阅读该文件获取完整工具调用与原始结果)",
                node, summary, ref);
    }

    // ---------- Aggressive：一次性头删 + history mmd 补偿 ----------

    private CompressionResult aggressiveCompress(List<Message> messages,
                                                 String workspaceId, String agentName,
                                                 OffloadStateManager.L3SessionState state) {
        // 1. 提取受保护消息（mmd 上下文 / mmd 注入，永不删）
        List<Message> protectedMsgs = new ArrayList<>();
        messages.removeIf(m -> {
            if (m.isMmdContextMessage() || m.isMmdInjection()) {
                protectedMsgs.add(m);
                return true;
            }
            return false;
        });

        // 2. 计算删除量：至少保留 2 条
        int maxDeletable = Math.max(0, messages.size() - AGGRESSIVE_MIN_KEEP);
        if (maxDeletable <= 0) {
            messages.addAll(protectedMsgs);
            return CompressionResult.of(CompressionResult.LEVEL_AGGRESSIVE, 0, true, -1);
        }

        // 3. tool pair 保护：删除点不能落在 tool_use→tool_result 中间
        int deleteCount = computeDeleteCount(messages, maxDeletable);

        // 4. user 消息保护：删除点不能越过第 2 条消息（保留锚点 USER）
        deleteCount = capDeleteForUserAnchor(messages, deleteCount);

        if (deleteCount <= 0) {
            messages.addAll(protectedMsgs);
            return CompressionResult.of(CompressionResult.LEVEL_AGGRESSIVE, 0, true, -1);
        }

        // 5. 头删
        List<Message> deleted = new ArrayList<>(messages.subList(0, deleteCount));
        messages.subList(0, deleteCount).clear();

        // 6. 恢复受保护消息（放回头部之前，保持顺序：受保护消息重新插到最前）
        messages.addAll(0, protectedMsgs);

        // 7. history mmd 补偿：为被删的旧轮次构建历史画布摘要注入
        String historyMmd = buildHistoryMmdInjection(deleted, workspaceId, agentName);
        if (StringUtils.isNotBlank(historyMmd)) {
            Message inj = Message.userMessage(historyMmd, null);
            inj.setMmdInjection(true);
            messages.add(1, inj);
        }

        return CompressionResult.of(CompressionResult.LEVEL_AGGRESSIVE, deleteCount, false,
                tokenCounter.countMessages(messages));
    }

    /**
     * 计算可删除的头部消息数，保证不拆散 tool_use→tool_result 对。
     * 从后向前调整：若第 deleteCount 条是 TOOL（结果），向前移到对应的 ASSISTANT 之前。
     */
    private int computeDeleteCount(List<Message> messages, int maxDeletable) {
        int count = maxDeletable;
        while (count > 0 && count < messages.size()) {
            Message at = messages.get(count - 1);
            if (at == null) {
                count--;
                continue;
            }
            if (at.getRole() == RoleType.TOOL && StringUtils.isNotBlank(at.getToolCallId())) {
                // 若该 tool_result 的 tool_use 不在删除范围内 → 前移
                String tid = at.getToolCallId();
                boolean paired = false;
                for (int i = 0; i < count; i++) {
                    Message m = messages.get(i);
                    if (m.getRole() == RoleType.ASSISTANT && m.getToolCalls() != null) {
                        for (var tc : m.getToolCalls()) {
                            if (tc != null && tid.equals(tc.getId())) {
                                paired = true;
                                break;
                            }
                        }
                    }
                    if (paired) {
                        break;
                    }
                }
                if (!paired) {
                    count--;
                    continue;
                }
            }
            break;
        }
        return count;
    }

    /**
     * user 锚点保护：保留 messages[0]（原始任务描述），最多删到 index 1 之前。
     */
    private int capDeleteForUserAnchor(List<Message> messages, int deleteCount) {
        if (deleteCount <= 1) {
            return deleteCount;
        }
        // 至少保留第一条 USER 锚点
        return Math.min(deleteCount, messages.size() - 1);
    }

    /**
     * 为被删除的旧轮次构建 history MMD 补偿（对齐后端 buildHistoryMmdInjection）。
     */
    private String buildHistoryMmdInjection(List<Message> deleted, String workspaceId, String agentName) {
        if (deleted == null || deleted.isEmpty()) {
            return null;
        }
        // 一次性读取 offload 索引，避免循环内重复读 jsonl
        Map<String, OffloadEntry> offloadMap = new HashMap<>();
        try {
            for (OffloadEntry e : offloadStorage.readOffloadEntries(workspaceId, agentName, workspaceId)) {
                if (StringUtils.isNotBlank(e.getToolCallId())) {
                    offloadMap.put(e.getToolCallId(), e);
                }
            }
        } catch (Exception ignored) {
            // ignore
        }

        StringBuilder sb = new StringBuilder();
        sb.append("【历史任务进度补偿】以下是最早若干轮次的简要记录（已被压缩释放 token，仅供参考）：\n");
        int shown = 0;
        for (Message m : deleted) {
            if (m == null || m.getRole() == null) {
                continue;
            }
            String content = StringUtils.abbreviate(StringUtils.defaultString(m.getContent()), 200);
            if (m.getRole() == RoleType.TOOL && StringUtils.isNotBlank(m.getToolCallId())) {
                OffloadEntry entry = offloadMap.get(m.getToolCallId());
                if (entry != null && StringUtils.isNotBlank(entry.getSummary())) {
                    content = StringUtils.abbreviate(entry.getSummary(), 200);
                }
            }
            if (StringUtils.isBlank(content)) {
                continue;
            }
            sb.append("- [").append(m.getRole().getValue()).append("] ").append(content).append('\n');
            if (++shown >= 8) {
                break;
            }
        }
        return shown > 0 ? sb.toString().trim() : null;
    }

    // ---------- Emergency：头删 + 尾删 + 截断 ----------

    /**
     * 极端兜底：优先头删，其次尾删，最后截断字符。
     * 目标：压缩到 emergencyTarget（60%）窗口。
     */
    private CompressionResult emergencyCompress(List<Message> messages, int targetTokens) {
        int before = tokenCounter.countMessages(messages);
        int replaced = 0;

        // 阶段 1：头删（受保护消息跳过），直到低于目标或只剩 2 条
        int guard = 0;
        while (tokenCounter.countMessages(messages) > targetTokens
                && messages.size() > AGGRESSIVE_MIN_KEEP && guard++ < 200) {
            int idx = -1;
            for (int i = 0; i < messages.size(); i++) {
                Message m = messages.get(i);
                if (m != null && !m.isMmdContextMessage() && !m.isMmdInjection()) {
                    idx = i;
                    break;
                }
            }
            if (idx < 0) {
                break;
            }
            messages.remove(idx);
            replaced++;
        }

        // 阶段 2：尾删（从头保护锚点后，从尾部开始删），直到低于目标
        guard = 0;
        while (tokenCounter.countMessages(messages) > targetTokens
                && messages.size() > AGGRESSIVE_MIN_KEEP && guard++ < 200) {
            int idx = -1;
            for (int i = messages.size() - 1; i >= 1; i--) { // 保留 messages[0] 锚点
                Message m = messages.get(i);
                if (m != null && !m.isMmdContextMessage() && !m.isMmdInjection()) {
                    idx = i;
                    break;
                }
            }
            if (idx < 0) {
                break;
            }
            messages.remove(idx);
            replaced++;
        }

        // 阶段 3：截断长消息正文到配置阈值（默认 2000 字）
        int truncateChars = genieConfig.getMemoryOffloadL3TruncateChars();
        if (tokenCounter.countMessages(messages) > targetTokens) {
            for (Message m : messages) {
                if (m == null || m.isMmdContextMessage() || m.isMmdInjection()) {
                    continue;
                }
                if (m.getContent() != null && m.getContent().length() > truncateChars) {
                    m.setContent(m.getContent().substring(0, truncateChars) + "...[截断]");
                    replaced++;
                }
            }
        }

        int after = tokenCounter.countMessages(messages);
        boolean stalled = after >= before && replaced == 0;
        return CompressionResult.of(CompressionResult.LEVEL_EMERGENCY, replaced, stalled, after);
    }

    // ---------- 辅助 ----------

    /**
     * 一次性读取 offload 索引（toolCallId → OffloadEntry），避免循环内重复读 jsonl。
     *
     * @param workspaceId 会话隔离键，不能为 null
     * @param agentName   offload agent 目录名，不能为 null
     * @return toolCallId → offload 条目映射；读取失败时返回空 Map
     */
    private Map<String, OffloadEntry> buildOffloadMap(String workspaceId, String agentName) {
        Map<String, OffloadEntry> map = new HashMap<>();
        try {
            // 注意：L3 使用完整 jsonl（不限 boundary），因为压缩针对"所有已 offload 的工具结果"
            for (OffloadEntry entry : offloadStorage.readOffloadEntries(workspaceId, agentName, workspaceId)) {
                if (StringUtils.isNotBlank(entry.getToolCallId())) {
                    map.put(entry.getToolCallId(), entry);
                }
            }
        } catch (Exception e) {
            log.debug("[OffloadL3] 读取 offload jsonl 失败 sessionId={}: {}", workspaceId, e.getMessage());
        }
        return map;
    }

    /**
     * 快速 heuristic 估算：基于内容长度（中文/1.7 + 其余/4 的近似）。
     */
    private int fastHeuristicEstimate(List<Message> messages) {
        int total = 0;
        for (Message m : messages) {
            if (m == null) {
                continue;
            }
            String content = m.getContent();
            if (content != null) {
                int cjk = 0, other = 0;
                for (int i = 0; i < content.length(); i++) {
                    char c = content.charAt(i);
                    if (c >= '\u4E00' && c <= '\u9FFF') {
                        cjk++;
                    } else {
                        other++;
                    }
                }
                total += (int) (cjk / 1.7 + other / 4.0);
            }
            if (m.getToolCalls() != null) {
                for (var tc : m.getToolCalls()) {
                    if (tc != null && tc.getFunction() != null) {
                        total += tc.getFunction().getName().length() / 4;
                        if (tc.getFunction().getArguments() != null) {
                            total += tc.getFunction().getArguments().length() / 4;
                        }
                    }
                }
            }
        }
        return total;
    }

    /**
     * 计算消息列表指纹（角色 + offloaded 标记 + 内容长度，最多前 50 条），用于判断消息是否未变。
     *
     * @param messages Agent 消息列表，可为 null
     * @return 指纹字符串
     */
    private String fingerprint(List<Message> messages) {
        StringBuilder sb = new StringBuilder();
        int count = 0;
        for (Message m : messages) {
            if (m == null) {
                continue;
            }
            sb.append(m.getRole()).append(':').append(m.isOffloaded()).append(':')
                    .append(StringUtils.defaultString(m.getContent()).length()).append('|');
            if (++count >= 50) {
                break;
            }
        }
        return sb.toString();
    }

    /**
     * Mild 压缩候选：一条可被摘要替换的 tool_result。
     *
     * @param msgIndex    消息在列表中的下标（0-based）
     * @param toolCallId  工具调用 ID
     * @param offloadEntry 对应的 offload 条目（含摘要与评分）
     */
    private static final class Candidate {
        final int msgIndex;
        final String toolCallId;
        final OffloadEntry offloadEntry;
        final int effectiveScore;

        Candidate(int msgIndex, String toolCallId, OffloadEntry entry) {
            this.msgIndex = msgIndex;
            this.toolCallId = toolCallId;
            this.offloadEntry = entry;
            this.effectiveScore = entry != null && entry.getScore() != null ? entry.getScore() : 5;
        }
    }
}