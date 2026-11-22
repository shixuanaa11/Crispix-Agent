package com.jd.genie.agent.memory.offload;

import com.jd.genie.agent.memory.dto.OffloadEntry;
import com.jd.genie.agent.memory.llm.executor.L2LlmExecutor;
import com.jd.genie.agent.memory.llm.prompt.L2Prompt;
import com.jd.genie.config.GenieConfig;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * offload-L2 无限画布维护，对齐前端 l2-mermaid.ts + before-agent-start.ts 的 mmd 管理。
 *
 * <p>职责：
 * <ul>
 *   <li>checkL2Trigger：node_id=null 条目达阈值（4）或距上次 L2 超时（500s）且有新 null 时触发</li>
 *   <li>runL2：领取 null 变 wait，经 LLM 输出 replace_blocks（行级 patch）或 write（全量），写回 mmd</li>
 *   <li>backfillNodeIds：node_mapping 回填 jsonl 的 node_id（硬约束：每个新 tool_call_id 必须映射）</li>
 * </ul>
 *
 * @author axuan
 * @since 1.0.0
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class CanvasBuilder {

    private static final DateTimeFormatter ISO_TS = DateTimeFormatter.ISO_LOCAL_DATE_TIME;
    private static final String STATUS_WAIT = "wait";
    private static final Pattern MMD_NODE_ID_RE = Pattern.compile("\\b(\\d+-N\\d+)\\b");

    private final SessionRegistry sessionRegistry;
    private final OffloadStorage offloadStorage;
    private final L2LlmExecutor l2LlmExecutor;
    private final GenieConfig genieConfig;

    /**
     * 检查是否触发 L2 并执行（L2 单飞 + l15Settled 门控）。
     *
     * @param workspaceId 会话隔离键，不能为 null
     * @param agentName   offload agent 目录名，不能为 null
     */
    public void maybeTrigger(String workspaceId, String agentName) {
        CanvasSessionState state = sessionRegistry.get(workspaceId);
        if (state == null || !state.isL15Settled()) {
            return; // L2 门控：必须等 L1.5 已判定
        }
        if (state.getActiveMmdFile() == null) {
            return; // 非长任务不建画布
        }
        if (!state.getL2Running().compareAndSet(false, true)) {
            return; // 单飞
        }
        try {
            List<OffloadEntry> all = offloadStorage.readOffloadEntries(workspaceId, agentName,
                    state.getSessionId());
            // task_switch_flush：仅处理 L1.5 边界之后的条目，任务切换后旧任务的 null 条目不归入新画布
            int boundary = state.getL15BoundaryEntryCount();
            List<OffloadEntry> nullEntries = new ArrayList<>();
            for (int i = 0; i < all.size(); i++) {
                if (boundary >= 0 && i < boundary) {
                    continue;
                }
                OffloadEntry entry = all.get(i);
                if (entry.getNodeId() == null || STATUS_WAIT.equals(entry.getNodeId())) {
                    nullEntries.add(entry);
                }
            }
            if (nullEntries.isEmpty()) {
                return;
            }
            if (!shouldTrigger(state, nullEntries)) {
                return;
            }
            runL2(state, workspaceId, agentName, all, nullEntries);
        } catch (Exception e) {
            log.warn("[CanvasBuilder] L2 执行失败 sessionId={}: {}", workspaceId, e.getMessage());
        } finally {
            state.getL2Running().set(false);
        }
    }

    /**
     * 判断是否满足 L2 触发条件（条件 A：null 条目标数达阈值；条件 B：距上次 L2 超时且有超重试阈值的条目）。
     *
     * @param state       会话状态，不能为 null
     * @param nullEntries 待处理的 null/wait 条目列表，不能为 null
     * @return 需要触发 L2 时返回 true
     */
    private boolean shouldTrigger(CanvasSessionState state, List<OffloadEntry> nullEntries) {
        int threshold = Math.max(1, genieConfig.getMemoryOffloadL2NullThreshold());
        long timeoutSeconds = Math.max(1L, genieConfig.getMemoryOffloadL2TimeoutSeconds());

        // 条件 A：null 条目标数达阈值
        int realNullCount = 0;
        for (OffloadEntry entry : nullEntries) {
            if (entry.getNodeId() == null) {
                realNullCount++;
            }
        }
        if (realNullCount >= threshold) {
            return true;
        }
        // 条件 B：距上次 L2 超时 + 存在超重试阈值的条目（node_id 为 null 或 wait）
        String lastTime = state.getLastL2TriggerTime();
        long nowMs = System.currentTimeMillis();
        boolean timeoutPassed = lastTime == null
                || (nowMs - parseIso(lastTime)) / 1000 >= timeoutSeconds;
        if (!timeoutPassed) {
            return false;
        }
        long waitRetrySeconds = Math.max(1L, genieConfig.getMemoryOffloadL2WaitRetrySeconds());
        for (OffloadEntry entry : nullEntries) {
            long ts = parseIso(entry.getTimestamp());
            if (ts > 0 && (nowMs - ts) / 1000 >= waitRetrySeconds) {
                return true;
            }
        }
        return realNullCount > 0;
    }

    /**
     * 领取 null 变 wait 并执行 L2 生成。
     */
    private void runL2(CanvasSessionState state, String workspaceId, String agentName,
                       List<OffloadEntry> all, List<OffloadEntry> nullEntries) {
        String mmdFile = state.getActiveMmdFile();
        String existingMmd = offloadStorage.readMmd(workspaceId, agentName, mmdFile);
        // 从 NNN-label.mmd 提取数字前缀；String.matches 是整串匹配，不能直接用于文件名
        String mmdPrefix = extractPrefix(mmdFile);

        // 组装 new entries（最大 L2_BATCH_SIZE 条）
        int batch = Math.max(1, genieConfig.getMemoryOffloadL2BatchSize());
        List<L2Prompt.NewEntry> newEntries = new ArrayList<>();
        for (OffloadEntry entry : nullEntries) {
            if (newEntries.size() >= batch) {
                break;
            }
            newEntries.add(new L2Prompt.NewEntry(
                    StringUtils.defaultString(entry.getToolCallId()),
                    StringUtils.defaultString(entry.getToolCall()),
                    StringUtils.defaultString(entry.getSummary()),
                    StringUtils.defaultString(entry.getTimestamp())));
        }

        L2LlmExecutor.L2Result result = l2LlmExecutor.generate(
                existingMmd, newEntries, null, null,
                StringUtils.defaultString(state.getActiveMmdLabel()),
                mmdPrefix, existingMmd != null ? existingMmd.length() : 0);
        if (result == null) {
            return;
        }

        // 应用 patch 写回 mmd
        String newMmd = applyPatch(existingMmd, result);
        if (StringUtils.isNotBlank(newMmd)) {
            offloadStorage.writeMmd(workspaceId, agentName, mmdFile, newMmd);
            state.setLastL2TriggerTime(nowIso());
            log.info("[CanvasBuilder] L2 更新画布 filename={} action={} chars={}->{} mapping={}",
                    mmdFile, result.getFileAction(),
                    existingMmd != null ? existingMmd.length() : 0,
                    newMmd.length(), result.getNodeMapping().size());
        }

        // 回填 node_id（对齐 backfillNodeIds）
        backfillNodeIds(state, workspaceId, agentName, all, result);
    }

    /**
     * 应用 replace_blocks（行级 patch）或 write（全量覆盖）。
     */
    private String applyPatch(String existingMmd, L2LlmExecutor.L2Result result) {
        if ("write".equals(result.getFileAction())) {
            return result.getMmdContent();
        }
        if (StringUtils.isBlank(existingMmd)) {
            return null;
        }
        if (result.getReplaceBlocks() == null || result.getReplaceBlocks().isEmpty()) {
            return existingMmd;
        }
        String[] lines = existingMmd.split("\n", -1);
        // 从后往前应用，避免行号偏移
        List<L2LlmExecutor.ReplaceBlock> sorted = new ArrayList<>(result.getReplaceBlocks());
        sorted.sort((a, b) -> Integer.compare(b.getStartLine(), a.getStartLine()));
        for (L2LlmExecutor.ReplaceBlock block : sorted) {
            int start = block.getStartLine() - 1; // 1-based 转 0-based
            if (start < 0 || start > lines.length) {
                log.warn("[CanvasBuilder] replace_block 越界 start={} totalLines={}", block.getStartLine(), lines.length);
                continue;
            }
            int end = Math.min(block.getEndLine(), lines.length); // inclusive, 1-based
            String[] replacement = StringUtils.splitPreserveAllTokens(block.getContent(), "\n");
            String[] newLines = new String[lines.length - (end - start) + replacement.length];
            System.arraycopy(lines, 0, newLines, 0, start);
            System.arraycopy(replacement, 0, newLines, start, replacement.length);
            System.arraycopy(lines, end, newLines, start + replacement.length, lines.length - end);
            lines = newLines;
        }
        return String.join("\n", lines);
    }

    /**
     * node_mapping 回填 jsonl node_id（对齐后端 backfillNodeIds）。
     *
     * fallback 规则：取映射中出现最多的 node（众数），未显式映射的 wait 条目回填到众数节点，
     * 保证每个新 tool_call_id 都映射到 node 的硬约束。
     */
    private void backfillNodeIds(CanvasSessionState state, String workspaceId, String agentName,
                                 List<OffloadEntry> all, L2LlmExecutor.L2Result result) {
        Map<String, String> mapping = result.getNodeMapping();
        boolean changed = false;
        String fallback = mostFrequentNode(mapping);
        if (fallback == null) {
            fallback = pickMmdDerivedFallback(state, workspaceId, agentName);
        }
        int boundary = state.getL15BoundaryEntryCount();
        for (int i = 0; i < all.size(); i++) {
            if (boundary >= 0 && i < boundary) {
                continue; // task_switch_flush：不回填旧任务条目
            }
            OffloadEntry entry = all.get(i);
            String mapped = mapping.get(entry.getToolCallId());
            if (StringUtils.isNotBlank(mapped)) {
                entry.setNodeId(mapped);
                changed = true;
            } else if (STATUS_WAIT.equals(entry.getNodeId()) && fallback != null) {
                entry.setNodeId(fallback);
                changed = true;
            }
        }
        if (changed) {
            offloadStorage.rewriteOffloadEntries(workspaceId, agentName, state.getSessionId(), all);
            log.info("[CanvasBuilder] backfill node_id sessionId={} mapped={} fallback={}",
                    state.getSessionId(), mapping.size(), fallback);
        }
    }

    /**
     * 取映射中出现次数最多的节点（众数），无映射时返回 null。
     *
     * @param mapping toolCallId → nodeId 映射，可为 null
     * @return 众数节点 id；映射为空时返回 null
     */
    private String mostFrequentNode(Map<String, String> mapping) {
        if (mapping == null || mapping.isEmpty()) {
            return null;
        }
        Map<String, Integer> freq = new LinkedHashMap<>();
        for (String node : mapping.values()) {
            freq.merge(node, 1, Integer::sum);
        }
        String best = null;
        int bestCount = 0;
        for (Map.Entry<String, Integer> e : freq.entrySet()) {
            if (e.getValue() > bestCount) {
                bestCount = e.getValue();
                best = e.getKey();
            }
        }
        return best;
    }

    /**
     * 从 mmd 内容提取现有节点中编号最大的 NodeId（对齐 pickMmdDerivedFallbackNodeId）。
     */
    private String pickMmdDerivedFallback(CanvasSessionState state, String workspaceId, String agentName) {
        String mmdFile = state.getActiveMmdFile();
        String content = offloadStorage.readMmd(workspaceId, agentName, mmdFile);
        if (StringUtils.isBlank(content)) {
            return null;
        }
        Matcher matcher = MMD_NODE_ID_RE.matcher(content);
        String best = null;
        int bestN = -1;
        while (matcher.find()) {
            String id = matcher.group(1);
            int dash = id.indexOf('-');
            if (dash <= 0) {
                continue;
            }
            String after = id.substring(dash + 1);
            if (!after.startsWith("N")) {
                continue;
            }
            try {
                int n = Integer.parseInt(after.substring(1));
                if (n > bestN) {
                    bestN = n;
                    best = id;
                }
            } catch (NumberFormatException ignored) {
                // skip
            }
        }
        return best;
    }

    /**
     * 解析 ISO 时间字符串为毫秒时间戳。
     *
     * @param iso ISO 时间字符串，可为 null 或空白
     * @return 毫秒时间戳；解析失败或为空时返回 0
     */
    private long parseIso(String iso) {
        if (StringUtils.isBlank(iso)) {
            return 0;
        }
        try {
            return LocalDateTime.parse(iso, ISO_TS).atZone(java.time.ZoneId.systemDefault())
                    .toInstant().toEpochMilli();
        } catch (Exception e) {
            try {
                return Instant.parse(iso).toEpochMilli();
            } catch (Exception e2) {
                return 0;
            }
        }
    }

    /**
     * 从 NNN-label.mmd 提取数字前缀（对齐 TaskBoundaryJudge.parseMmdNumber）。
     */
    private String extractPrefix(String mmdFile) {
        if (StringUtils.isBlank(mmdFile)) {
            return "000";
        }
        int dash = mmdFile.indexOf('-');
        if (dash > 0) {
            String num = mmdFile.substring(0, dash);
            try {
                return String.format("%03d", Integer.parseInt(num));
            } catch (NumberFormatException ignored) {
                // fall through
            }
        }
        return "000";
    }

    /**
     * 生成当前系统时间（ISO_LOCAL_DATE_TIME 格式）。
     *
     * @return 当前时间字符串
     */
    private String nowIso() {
        return LocalDateTime.now().format(ISO_TS);
    }
}