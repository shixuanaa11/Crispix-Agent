package com.jd.genie.agent.memory.offload;

import com.jd.genie.agent.dto.Message;
import com.jd.genie.agent.memory.dto.TaskJudgment;
import com.jd.genie.agent.memory.llm.executor.L15LlmExecutor;
import com.jd.genie.agent.memory.llm.prompt.L15Prompt;
import com.jd.genie.config.GenieConfig;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * L1.5 任务边界判定，对齐后端 before-agent-start.ts 的 handleTaskTransition。
 *
 * <p>职责：
 * <ul>
 *   <li>run(query) 后判定 taskCompleted / isLongTask / isContinuation / 新任务 label</li>
 *   <li>isLongTask=false 时置空 activeMmd=null</li>
 *   <li>按 continuationMmdFile 或 createNewMmd 切换画布</li>
 *   <li>LLM 判定失败时按 L15_RETRY_DELAY_MS=3000 重试，仍失败走 failSafe 并置 activeMmd=null</li>
 * </ul>
 *
 * <p>按 hash 去重：用 session 的 recentMessages + currentMmd 组装 prompt hash，
 * 同 hash 不再重复调用 LLM。
 *
 * @author axuan
 * @since 1.0.0
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class TaskBoundaryJudge {

    private static final int RECENT_MESSAGES = 6;
    private static final int MAX_AVAILABLE_MMDS = 10;

    private final SessionRegistry sessionRegistry;
    private final OffloadStorage offloadStorage;
    private final L15LlmExecutor l15LlmExecutor;
    private final GenieConfig genieConfig;

    /**
     * 判定任务边界并执行画布切换（由 React/PlanSolve handler 在 run 之后接入 memory pipeline）。
     *
     * @param workspaceId 会话隔离键（= conversationId），不能为 null
     * @param agentName   offload agent 目录名，不能为 null
     * @param recent      agent memory 提供的 recentMessages，可为 null
     * @param turnIndex   当前轮次；-1 表示不参与同轮去重（PlanSolve 的 planning/executor 复用 turnIndex）
     */
    public void judgeAndTransition(String workspaceId, String agentName,
                                   List<Message> recent, int turnIndex) {
        if (StringUtils.isAnyBlank(workspaceId)) {
            return;
        }
        CanvasSessionState state = sessionRegistry.getOrCreate(workspaceId);
        if (state == null) {
            return;
        }
        // PlanSolve 的 planning/executor 复用同一 turnIndex，同轮只判定一次；
        // slave 与 master 并发时用 synchronized 保证不重复判定
        synchronized (state) {
            if (turnIndex >= 0 && state.getLastJudgedTurnIndex() == turnIndex) {
                return;
            }
            state.setLastJudgedTurnIndex(turnIndex);
        }
        try {
            String recentText = buildRecentMessages(recent);
            String currentMmdFile = state.getActiveMmdFile();
            String currentMmdContent = offloadStorage.readMmd(workspaceId, agentName, currentMmdFile);
            L15Prompt.CurrentMmd currentMmd = currentMmdFile != null
                    ? new L15Prompt.CurrentMmd(currentMmdFile, StringUtils.defaultString(currentMmdContent),
                    offloadMmdPath(agentName, currentMmdFile))
                    : null;

            List<L15Prompt.MmdMeta> metas = buildMetas(workspaceId, agentName, state, currentMmdFile);

            // 按 prompt hash 去重：同 hash 不再重复调用 LLM
            String promptHash = promptHash(recentText, currentMmdFile, metas);
            if (promptHash.equals(state.getLastL15PromptHash()) && state.isL15Settled()) {
                return;
            }

            TaskJudgment judgment = l15LlmExecutor.judge(recentText, currentMmd, metas);
            if (judgment == null) {
                // LLM 首次判定失败，按重试延迟休眠后重试一次
                if (genieConfig.getMemoryOffloadL15RetryDelayMs() > 0) {
                    try {
                        Thread.sleep(genieConfig.getMemoryOffloadL15RetryDelayMs());
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                }
                judgment = l15LlmExecutor.judge(recentText, currentMmd, metas);
            }
            if (judgment == null) {
                handleFailSafe(state, workspaceId, agentName);
                state.setLastL15PromptHash(promptHash);
                return;
            }

            state.setL15ConsecutiveNullCount(0);
            handleTaskTransition(state, workspaceId, agentName, judgment);
            // 记录判定结果供 PlanSolve checkpoint 用：isContinuation 区分延续旧任务与开启新任务
            state.setLastJudgment(judgment);
            // 对齐后端 pushBoundary(entryCounter)：为 offload-L2 记录边界，供 tool_call / task_switch_flush 使用
            pushBoundary(state, workspaceId, agentName);
            state.setLastL15PromptHash(promptHash);
            state.setL15Settled(true);
            persistCanvasState(workspaceId, agentName, state);
            log.info("[TaskBoundaryJudge] 判定完成 sessionId={} completed={} long={} cont={} label={} mmd={}",
                    workspaceId, judgment.isTaskCompletedOrNull(), judgment.isLongTaskOrNull(),
                    judgment.isContinuationOrNull(), judgment.getNewTaskLabel(),
                    state.getActiveMmdFile());
        } catch (Exception e) {
            log.warn("[TaskBoundaryJudge] 判定执行失败 sessionId={}: {}", workspaceId, e.getMessage());
            handleFailSafe(state, workspaceId, agentName);
        }
    }

    /**
     * 判断当前会话是否延续旧任务（"继续执行"场景）。
     *
     * <p>PlanSolve Checkpoint-Resume 恢复判定使用：用户新会话"继续执行"时，
     * isContinuation=true 则延续旧任务；否则开启新任务并清理废弃的旧 checkpoint。
     *
     * <p>未判定（lastJudgment 为 null）时按 false 处理，不误判开启新任务。
     *
     * @param workspaceId 会话隔离键（judgeAndTransition 中 = context.sessionId），可为 null
     * @return 延续旧任务返回 true；否则返回 false
     */
    public boolean isContinuation(String workspaceId) {
        CanvasSessionState state = sessionRegistry.get(workspaceId);
        return state != null && state.getLastJudgment() != null
                && state.getLastJudgment().isContinuationOrNull();
    }

    /**
     * 按判定结果执行画布切换（对齐 handleTaskTransition）。
     */
    private void handleTaskTransition(CanvasSessionState state, String workspaceId, String agentName,
                                      TaskJudgment judgment) {
        boolean completed = judgment.isTaskCompletedOrNull();
        boolean continuation = judgment.isContinuationOrNull();
        boolean longTask = judgment.isLongTaskOrNull();
        String currentMmd = state.getActiveMmdFile();
        String contFile = judgment.getContinuationMmdFile();
        String newLabel = judgment.getNewTaskLabel();

        if (completed) {
            if (continuation && StringUtils.isNotBlank(contFile)) {
                reactivateMmd(state, workspaceId, agentName, contFile);
            } else if (longTask && StringUtils.isNotBlank(newLabel)) {
                String currentLabel = currentMmd != null ? stripLabel(currentMmd) : null;
                if (!newLabel.equals(currentLabel)) {
                    createNewMmd(state, workspaceId, agentName, newLabel);
                }
            } else if (continuation && StringUtils.isBlank(contFile)) {
                if (currentMmd == null) {
                    state.setActiveMmdFile(null);
                    state.setActiveMmdLabel(null);
                }
            } else {
                // 任务已完成的兜底：清空活跃画布
                state.setActiveMmdFile(null);
                state.setActiveMmdLabel(null);
            }
        } else {
            if (continuation) {
                if (currentMmd == null && StringUtils.isNotBlank(contFile)) {
                    reactivateMmd(state, workspaceId, agentName, contFile);
                }
            } else if (longTask && StringUtils.isNotBlank(newLabel)) {
                String currentLabel = currentMmd != null ? stripLabel(currentMmd) : null;
                if (!newLabel.equals(currentLabel)) {
                    createNewMmd(state, workspaceId, agentName, newLabel);
                }
            }
        }
    }

    /**
     * 新建 {@code mmds/{NNN}-{label}.mmd} 并设为活跃画布（createNewMmd 实现）。
     */
    private void createNewMmd(CanvasSessionState state, String workspaceId, String agentName, String label) {
        int num = nextMmdNumber(state, workspaceId, agentName);
        String padded = String.format("%03d", num);
        String filename = padded + "-" + sanitizeLabel(label) + ".mmd";
        state.setActiveMmdFile(filename);
        state.setActiveMmdLabel(sanitizeLabel(label));
        String initial = "flowchart TD\n    " + padded + "-N1[\"" + sanitizeLabel(label) + "\"]\n";
        offloadStorage.writeMmd(workspaceId, agentName, filename, initial);
        state.getMmdMetaMap().put(filename, sanitizeLabel(label));
        log.info("[TaskBoundaryJudge] 新建画布 filename={}", filename);
    }

    /**
     * 重新激活指定历史画布为当前活跃画布；文件缺失时重建脚手架。
     */
    private void reactivateMmd(CanvasSessionState state, String workspaceId, String agentName, String contFile) {
        if (StringUtils.isBlank(contFile)) {
            return;
        }
        String current = state.getActiveMmdFile();
        if (current != null && !current.equals(contFile)) {
            cleanupIfEmptyShell(state, workspaceId, agentName, current);
        }
        String label = stripLabel(contFile);
        state.setActiveMmdFile(contFile);
        state.setActiveMmdLabel(label);
        String existing = offloadStorage.readMmd(workspaceId, agentName, contFile);
        if (StringUtils.isBlank(existing)) {
            int num = parseMmdNumber(contFile);
            String prefix = num > 0 ? String.format("%03d", num) : "000";
            offloadStorage.writeMmd(workspaceId, agentName, contFile,
                    "flowchart TD\n    " + prefix + "-N1[\"" + label + "\"]\n");
            log.warn("[TaskBoundaryJudge] 激活的画布文件为空，已重建脚手架 {}", contFile);
        }
        state.getMmdMetaMap().put(contFile, label);
    }

    /**
     * 对齐 isEmptyShellMmd + cleanupIfEmptyShell：清理仅剩脚手架的旧画布（少于等于 3 行且无元数据）。
     */
    private void cleanupIfEmptyShell(CanvasSessionState state, String workspaceId, String agentName,
                                     String oldFilename) {
        if (StringUtils.isBlank(oldFilename)) {
            return;
        }
        try {
            String content = offloadStorage.readMmd(workspaceId, agentName, oldFilename);
            if (StringUtils.isBlank(content)) {
                return;
            }
            String trimmed = content.trim();
            if (trimmed.contains("%%{")) {
                return;
            }
            long nonEmptyLines = trimmed.split("\n").length;
            if (nonEmptyLines <= 3) {
                // 空壳画布：清空文件并移除元数据
                offloadStorage.writeMmd(workspaceId, agentName, oldFilename, "");
                state.getMmdMetaMap().remove(oldFilename);
                log.info("[TaskBoundaryJudge] 清理空壳画布 {}", oldFilename);
            }
        } catch (Exception e) {
            log.debug("[TaskBoundaryJudge] cleanupIfEmptyShell 异常: {}", e.getMessage());
        }
    }

    /**
     * failSafe 兜底：连续判定失败计数加一，超阈值则清空 activeMmd=null。
     */
    private void handleFailSafe(CanvasSessionState state, String workspaceId, String agentName) {
        state.setL15ConsecutiveNullCount(state.getL15ConsecutiveNullCount() + 1);
        if (state.getL15ConsecutiveNullCount() >= genieConfig.getMemoryOffloadL15NullThreshold()) {
            state.setActiveMmdFile(null);
            state.setActiveMmdLabel(null);
        }
        // 兜底仍记录边界，供后续 L2 触发判断
        pushBoundary(state, workspaceId, agentName);
        state.setL15Settled(true);
        log.warn("[TaskBoundaryJudge] L1.5 failSafe sessionId={} nullCount={}",
                state.getSessionId(), state.getL15ConsecutiveNullCount());
    }

    /**
     * 对齐后端 pushBoundary(entryCounter)：记录当前 offload 条目数，供 offload-L2 的 tool_call / task_switch_flush 使用。
     */
    private void pushBoundary(CanvasSessionState state, String workspaceId, String agentName) {
        try {
            List<com.jd.genie.agent.memory.dto.OffloadEntry> entries =
                    offloadStorage.readOffloadEntries(workspaceId, agentName, state.getSessionId());
            state.setL15BoundaryEntryCount(entries.size());
            log.debug("[TaskBoundaryJudge] pushBoundary sessionId={} entryCount={}",
                    state.getSessionId(), entries.size());
        } catch (Exception e) {
            log.debug("[TaskBoundaryJudge] pushBoundary 异常: {}", e.getMessage());
        }
    }

    private String buildRecentMessages(List<Message> messages) {
        if (messages == null || messages.isEmpty()) {
            return "(none)";
        }
        StringBuilder sb = new StringBuilder();
        int start = Math.max(0, messages.size() - RECENT_MESSAGES);
        for (int i = start; i < messages.size(); i++) {
            Message m = messages.get(i);
            if (m == null) {
                continue;
            }
            sb.append(m.getRole()).append(": ")
                    .append(StringUtils.abbreviate(StringUtils.defaultString(m.getContent()), 500))
                    .append('\n');
        }
        return sb.toString();
    }

    private List<L15Prompt.MmdMeta> buildMetas(String workspaceId, String agentName,
                                               CanvasSessionState state, String excludeFile) {
        List<L15Prompt.MmdMeta> metas = new ArrayList<>();
        Map<String, String> mmdIndex = new java.util.LinkedHashMap<>(state.getMmdMetaMap());
        // 内存索引为空时，从 state.json 重建历史 mmd 索引
        if (mmdIndex.isEmpty()) {
            mmdIndex.putAll(offloadStorage.readMmdIndex(workspaceId, agentName));
        }
        int count = 0;
        for (Map.Entry<String, String> entry : mmdIndex.entrySet()) {
            if (count >= MAX_AVAILABLE_MMDS) {
                break;
            }
            String filename = entry.getKey();
            if (filename.equals(excludeFile)) {
                continue;
            }
            metas.add(new L15Prompt.MmdMeta(filename, offloadMmdPath(agentName, filename),
                    entry.getValue(), 0, 0, 0, null));
            count++;
        }
        return metas;
    }

    private int nextMmdNumber(CanvasSessionState state, String workspaceId, String agentName) {
        int maxOnDisk = state.getMmdCounter();
        Map<String, String> index = state.getMmdMetaMap();
        if (index.isEmpty()) {
            index.putAll(offloadStorage.readMmdIndex(workspaceId, agentName));
        }
        for (String filename : index.keySet()) {
            int num = parseMmdNumber(filename);
            if (num > maxOnDisk) {
                maxOnDisk = num;
            }
        }
        int next = Math.max(maxOnDisk, state.getMmdCounter()) + 1;
        state.setMmdCounter(next);
        return next;
    }

    private int parseMmdNumber(String filename) {
        if (StringUtils.isBlank(filename)) {
            return 0;
        }
        int dash = filename.indexOf('-');
        if (dash <= 0) {
            return 0;
        }
        try {
            return Integer.parseInt(filename.substring(0, dash));
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    private String stripLabel(String filename) {
        if (StringUtils.isBlank(filename)) {
            return "";
        }
        String noPrefix = filename.replaceFirst("^\\d+-", "");
        return noPrefix.replaceFirst("\\.mmd$", "");
    }

    private String sanitizeLabel(String label) {
        if (StringUtils.isBlank(label)) {
            return "task";
        }
        String cleaned = label.trim().replaceAll("[\\s/\\\\]+", "-");
        if (cleaned.length() > 30) {
            cleaned = cleaned.substring(0, 30);
        }
        return cleaned;
    }

    private String offloadMmdPath(String agentName, String mmdFile) {
        return ".memory/context-offload/" + agentName + "/mmds/" + mmdFile;
    }

    private String promptHash(String recentText, String currentMmdFile, List<L15Prompt.MmdMeta> metas) {
        StringBuilder sb = new StringBuilder();
        sb.append(recentText).append('|').append(currentMmdFile);
        for (L15Prompt.MmdMeta m : metas) {
            sb.append('|').append(m.filename);
        }
        return sb.toString();
    }

    private void persistCanvasState(String workspaceId, String agentName, CanvasSessionState state) {
        try {
            offloadStorage.persistCanvasState(workspaceId, agentName,
                    state.getActiveMmdFile(), state.getActiveMmdLabel(),
                    state.getMmdCounter(), new java.util.LinkedHashMap<>(state.getMmdMetaMap()),
                    state.getL15BoundaryEntryCount());
        } catch (Exception e) {
            log.debug("[TaskBoundaryJudge] persistCanvasState 异常: {}", e.getMessage());
        }
    }
}