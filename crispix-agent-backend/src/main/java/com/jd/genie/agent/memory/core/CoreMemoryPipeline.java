package com.jd.genie.agent.memory.core;

import com.jd.genie.agent.memory.core.checkpoint.CheckpointManager;
import com.jd.genie.agent.memory.core.persona.CoreL3PersonaGenerator;
import com.jd.genie.agent.memory.core.persona.PersonaFileStore;
import com.jd.genie.agent.memory.core.recall.AutoRecall;
import com.jd.genie.agent.memory.core.record.CoreL1Extractor;
import com.jd.genie.agent.memory.core.record.L0Recorder;
import com.jd.genie.agent.memory.core.scene.CoreL2SceneGenerator;
import com.jd.genie.agent.memory.core.scene.SceneBlockStore;
import com.jd.genie.agent.memory.core.store.model.MemoryL0Conversation;
import com.jd.genie.agent.memory.core.store.model.MemoryRecordEntry;
import com.jd.genie.agent.memory.core.store.record.MemoryRecordStore;
import com.jd.genie.agent.memory.core.store.retrieve.MemoryVectorStore;
import com.jd.genie.config.GenieConfig;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.stereotype.Component;

import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 长期记忆 core 管线门面（对齐 v7 §7.2 调度节奏）。
 *
 * <p>职责：
 * <ul>
 *   <li><b>L0</b>：{@link L0Recorder} 写入数据本体（本地 SQLite / 线上 conversations JSONL）；</li>
 *   <li><b>L1</b>：{@link CoreL1Extractor} 情境切分 + 三类抽取（数据本体 + 检索索引）；</li>
 *   <li><b>L2</b>：{@link CoreL2SceneGenerator} LLM 场景块整合；</li>
 *   <li><b>L3</b>：{@link CoreL3PersonaGenerator} LLM 画像生成（first/incremental）；</li>
 *   <li><b>Recall</b>：{@link AutoRecall} 经 {@link MemoryVectorStore} 召回注入。</li>
 * </ul>
 *
 * <p>断点（v7 §7.7）：{@link CheckpointManager} 持久化 {@code l1_extraction_cursor} /
 * {@code last_scene_name} / {@code conversation_count} / {@code memories_since_last_persona}，
 * 重启后从上次 cursor 增量处理，不重复采集。L0 增量读 / 最近 N 条 / 按类型过滤走
 * {@link MemoryRecordStore}（本地 SQLite / 线上文件）。
 *
 * <p>触发节奏（v7 §7.2）：warm-up 阈值 1→2→4→8→N 递增，稳态后每 {@code everyNConversations=5} 条消息触发一次 L1；
 * 会话空闲超过 {@code idle_flush_ms} 且有待处理 L0 时由 {@link PipelineManager} 兜底触发；
 * L1 后异步执行 L2 场景整合 + L3 persona 触发（PERSONA_UPDATE_REQUEST 信号 / 冷启动 / 阈值）。
 *
 * @author axuan
 * @since 1.0.0
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class CoreMemoryPipeline {

    private final MemoryRecordStore recordStore;
    private final MemoryVectorStore memoryVectorStore;
    private final L0Recorder l0Recorder;
    private final CoreL1Extractor coreL1Extractor;
    private final CoreL2SceneGenerator coreL2SceneGenerator;
    private final CoreL3PersonaGenerator coreL3PersonaGenerator;
    private final SceneBlockStore sceneBlockStore;
    private final PersonaFileStore personaFileStore;
    private final AutoRecall autoRecall;
    private final GenieConfig genieConfig;
    private final CheckpointManager checkpointManager;
    private final PipelineManager pipelineManager;
    private final com.jd.genie.agent.memory.llm.MemoryLlmClient memoryLlmClient;

    /** 每满 N 条消息触发一次 L1（warm-up 毕业后的稳态阈值，对齐 everyNConversations=5）。 */
    public static final int EVERY_N_CONVERSATIONS = 5;

    /** 单次 L1 最大处理消息数。 */
    private static final int L1_BATCH_LIMIT = 200;

    /** per-workspace L1 失败重试计数（L1 成功后清零）。 */
    private final Map<String, AtomicInteger> l1RetryCounts = new ConcurrentHashMap<>();

    /** per-workspace L2 计划触发时间（downward-only：只降不升）。 */
    private final Map<String, Long> l2ScheduleAt = new ConcurrentHashMap<>();

    /** per-workspace 上次 L2 完成时间。 */
    private final Map<String, Long> lastL2RunTime = new ConcurrentHashMap<>();

    /** per-workspace 最后活跃时间（max-interval 冷会话豁免用）。 */
    private final Map<String, Long> lastActiveAt = new ConcurrentHashMap<>();

    /** 正在执行的 L2 workspace 集合（防重入）。 */
    private final Set<String> l2Running = ConcurrentHashMap.newKeySet();

    /** L3 全局互斥：运行中标记 + pending 去重。 */
    private final AtomicBoolean l3Running = new AtomicBoolean(false);
    private final AtomicBoolean l3Pending = new AtomicBoolean(false);

    private ScheduledExecutorService l1RetryScheduler;
    private ScheduledExecutorService l2Scheduler;

    @PostConstruct
    public void init() {
        pipelineManager.setL1FlushHandler(this::flushL1);
        l1RetryScheduler = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "memory-core-l1-retry");
            t.setDaemon(true);
            return t;
        });
        l2Scheduler = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "memory-core-l2-timer");
            t.setDaemon(true);
            return t;
        });
        // L2 定时器扫描（粒度 30s，对齐 L2 timer 调度语义）
        l2Scheduler.scheduleWithFixedDelay(this::scanL2Schedule, 30, 30, TimeUnit.SECONDS);
    }

    @PreDestroy
    public void destroy() {
        if (l1RetryScheduler != null) {
            l1RetryScheduler.shutdownNow();
        }
        if (l2Scheduler != null) {
            l2Scheduler.shutdownNow();
        }
    }

    // ─────────────────────────── L0 ───────────────────────────

    /**
     * 记录一条 L0 消息（agent_end 调用），并按节奏触发 L1。
     *
     * <p>warm-up 节流（v7 §7.2）：L1 触发阈值 1→2→4→8→N 递增（见 {@link #nextWarmupThreshold}），
     * 冷启动快速积累画像；稳态后固定每 N 条触发。阈值持久化于 checkpoint。
     *
     * @param workspaceId    会话隔离键，不能为 null
     * @param sessionKey     会话标识
     * @param conversationId 对话 ID
     * @param role           消息角色（user / assistant / tool）
     * @param text           消息文本；null 或空白时跳过，不记录
     * @return 是否触发了 L1；core 未启用或文本为空时返回 {@code false}
     */
    public boolean recordMessage(String workspaceId, String sessionKey, String conversationId,
                                 String role, String text) {
        if (!active()) {
            return false;
        }
        if (text == null || text.isBlank()) {
            return false;
        }
        l0Recorder.record(workspaceId, sessionKey, conversationId, role, text);
        checkpointManager.pluginStartTimestamp(workspaceId);
        pipelineManager.touch(workspaceId, sessionKey, conversationId);
        lastActiveAt.put(workspaceId, System.currentTimeMillis());
        long count = checkpointManager.incrementPipelineState(
                workspaceId, CheckpointManager.KEY_CONVERSATION_COUNT, 1);
        long threshold = warmupThreshold(workspaceId);
        if (count >= threshold) {
            checkpointManager.setPipelineState(workspaceId, CheckpointManager.KEY_CONVERSATION_COUNT, 0);
            long steadyN = Math.max(1, genieConfig.getMemoryCoreEveryNConversations());
            long next = nextWarmupThreshold(threshold, steadyN);
            if (next != threshold) {
                checkpointManager.setPipelineState(workspaceId, CheckpointManager.KEY_WARMUP_THRESHOLD, next);
            }
            CompletableFuture.runAsync(() -> runL1(workspaceId, sessionKey, conversationId));
            return true;
        }
        return false;
    }

    /**
     * 强制触发一次 L1（会话结束时兜底 flush / idle timer 回调）。
     *
     * @param workspaceId    会话隔离键；为 null 或 core 未启用时直接返回
     * @param sessionKey     会话标识
     * @param conversationId 对话 ID
     */
    public void flushL1(String workspaceId, String sessionKey, String conversationId) {
        if (!active() || workspaceId == null) {
            return;
        }
        long pending = checkpointManager.getPipelineStateLong(
                workspaceId, CheckpointManager.KEY_CONVERSATION_COUNT);
        if (pending > 0) {
            checkpointManager.setPipelineState(workspaceId, CheckpointManager.KEY_CONVERSATION_COUNT, 0);
            CompletableFuture.runAsync(() -> {
                runL1(workspaceId, sessionKey, conversationId);
                // S2 · 断点记忆（G7）：会话收尾时提取"断点总结"写入 L1，供续会话直接恢复
                captureInterruptSummary(workspaceId, conversationId);
            });
        }
    }

    /**
     * warm-up 阈值推进：1→2→4→8→N（对齐 v7 §7.2）。达到稳态 N 后恒定。
     *
     * @param current 当前触发阈值
     * @param steadyN 稳态阈值（= everyNConversations）
     * @return 下一轮触发阈值
     */
    public static long nextWarmupThreshold(long current, long steadyN) {
        long n = Math.max(1, steadyN);
        if (current >= n) {
            return n;
        }
        return Math.min(current * 2, n);
    }

    /**
     * 当前 warm-up 触发阈值（checkpoint 持久化；缺失时从 1 起步）。
     */
    private long warmupThreshold(String workspaceId) {
        long t = checkpointManager.getPipelineStateLong(
                workspaceId, CheckpointManager.KEY_WARMUP_THRESHOLD);
        return t >= 1 ? t : 1;
    }

    // ─────────────────────────── L1 → L2 → L3 ───────────────────────────

    private void runL1(String workspaceId, String sessionKey, String conversationId) {
        try {
            CheckpointManager.RunnerState rs = checkpointManager.getRunnerState(workspaceId, sessionKey);
            long cursor = rs != null ? rs.l1ExtractionCursor() : 0;
            // 冷启动时间戳兜底：不处理启动前历史消息
            long startTs = checkpointManager.pluginStartTimestamp(workspaceId);
            cursor = Math.max(cursor, startTs);
            String previousScene = rs != null ? rs.lastSceneName() : null;

            List<MemoryL0Conversation> pending =
                    recordStore.listL0After(workspaceId, cursor, L1_BATCH_LIMIT);
            if (pending.isEmpty()) {
                return;
            }
            String newMessages = buildMessagesText(pending);
            CoreL1Extractor.ExtractResult result =
                    coreL1Extractor.extract(workspaceId, previousScene, "", newMessages, conversationId);

            // 推进 checkpoint：l1_extraction_cursor = 本批最后一条 recorded_at
            long newCursor = pending.get(pending.size() - 1).recordedAt();
            checkpointManager.updateRunnerState(
                    workspaceId, sessionKey, null, newCursor, result.lastSceneName());
            checkpointManager.setPipelineState(
                    workspaceId, CheckpointManager.KEY_LAST_EXTRACTION_TIME, System.currentTimeMillis());

            // L1 成功：清零重试计数
            AtomicInteger retry = l1RetryCounts.remove(workspaceId);
            if (retry != null && retry.get() > 0) {
                log.info("[MemoryCore][Pipeline] L1 重试后成功 workspaceId={} 曾失败次数={}", workspaceId, retry.get());
            }

            if (result.saved() > 0) {
                // L2 downward-only timer：延迟 l2DelayAfterL1Ms（对齐 PR 4-D），minFloor = 上次 L2 + minInterval
                advanceL2Timer(workspaceId);
            }
        } catch (Exception e) {
            log.warn("[MemoryCore][Pipeline] L1 执行失败 workspaceId={}: {}", workspaceId, e.getMessage());
            scheduleL1Retry(workspaceId, sessionKey, conversationId);
        }
    }

    /**
     * S2 · 断点记忆（G7 对齐）：从最近一批 L0 消息提取"断点总结"写入 L1。
     *
     * <p>会话中断后，续会话 auto-recall 能直接召回断点细节（已完成/待办/进度），
     * 省去额外 read_file 探查。无进行中任务时 LLM 返回 null，跳过写入。
     *
     * @param workspaceId    会话隔离键
     * @param conversationId 对话 ID
     */
    private void captureInterruptSummary(String workspaceId, String conversationId) {
        try {
            if (!genieConfig.isMemoryCoreInterruptSummaryEnabled() || workspaceId == null) {
                return;
            }
            int batch = Math.max(1, genieConfig.getMemoryCoreInterruptSummaryBatch());
            List<MemoryL0Conversation> recent =
                    recordStore.listRecentL0(workspaceId, batch);
            if (recent.isEmpty()) {
                return;
            }
            String recentText = buildMessagesText(recent);
            String output = memoryLlmClient.ask(com.jd.genie.agent.memory.llm.MemoryLlmTask.L1,
                    com.jd.genie.agent.memory.core.llm.CorePrompts.buildInterruptSummaryUserPrompt(recentText));
            if (StringUtils.isBlank(output)) {
                return;
            }
            com.alibaba.fastjson.JSONObject parsed = parseInterruptSummary(output);
            if (parsed == null || StringUtils.isBlank(parsed.getString("content"))) {
                return;
            }
            String content = parsed.getString("content").trim();
            int priority = parsed.getIntValue("priority");
            if (priority <= 0) {
                priority = 90;
            }
            String recordId = "l1_" + java.util.UUID.randomUUID().toString().replace("-", "");
            List<String> sourceIds = recent.stream()
                    .map(MemoryL0Conversation::recordId)
                    .collect(java.util.stream.Collectors.toList());
            long now = System.currentTimeMillis();
            String id = recordStore.insertL1(workspaceId, new MemoryRecordEntry(
                    recordId, content, MemoryRecordEntry.TYPE_EPISODIC, priority, null,
                    conversationId, sourceIds, List.of(), now, now));
            if (id != null) {
                // 断点记忆同步到检索索引（线上模式必要；sqlite/pgvector 单库免双写，insertL1 已同步向量/FTS）
                if (!"sqlite".equals(recordStore.provider())
                        && !"pgvector".equals(recordStore.provider())) {
                    java.util.Map<String, Object> meta = new java.util.HashMap<>();
                    meta.put("recordId", recordId);
                    meta.put("priority", priority);
                    meta.put("conversationId", conversationId);
                    meta.put("sourceMessageIds", sourceIds);
                    meta.put("timestamps", List.of());
                    meta.put("createdAt", now);
                    meta.put("updatedAt", now);
                    memoryVectorStore.upsert(workspaceId, MemoryRecordEntry.TYPE_EPISODIC,
                            content, meta);
                }
            }
            log.info("[MemoryCore][Pipeline] 断点记忆提取完成 workspaceId={} recordId={} chars={}",
                    workspaceId, recordId, content.length());
        } catch (Exception e) {
            log.warn("[MemoryCore][Pipeline] 断点记忆提取失败 workspaceId={}: {}", workspaceId, e.getMessage());
        }
    }

    /**
     * 解析断点总结 LLM 输出（兼容纯 JSON 与数组包装）。
     *
     * @param output LLM 原始输出
     * @return 解析出的 JSON 对象；无法解析或为 null 时返回 {@code null}
     */
    private com.alibaba.fastjson.JSONObject parseInterruptSummary(String output) {
        String cleaned = output.trim();
        if (cleaned.startsWith("```")) {
            int firstNl = cleaned.indexOf('\n');
            if (firstNl >= 0) {
                cleaned = cleaned.substring(firstNl + 1);
            }
            if (cleaned.endsWith("```")) {
                cleaned = cleaned.substring(0, cleaned.length() - 3);
            }
            cleaned = cleaned.trim();
        }
        if ("null".equalsIgnoreCase(cleaned)) {
            return null;
        }
        try {
            Object parsed = com.alibaba.fastjson.JSON.parse(cleaned);
            if (parsed instanceof com.alibaba.fastjson.JSONObject o) {
                return o;
            }
            if (parsed instanceof com.alibaba.fastjson.JSONArray a && !a.isEmpty()) {
                com.alibaba.fastjson.JSONObject first = a.getJSONObject(0);
                return first;
            }
        } catch (Exception ignored) {
            // fall through
        }
        return null;
    }

    /**
     * L2 downward-only timer（对齐 PR 4-D advanceL2Timer）：只在目标时间比当前计划更早时移动计划。
     */
    private void advanceL2Timer(String workspaceId) {
        long now = System.currentTimeMillis();
        Long lastL2 = lastL2RunTime.get(workspaceId);
        Long current = l2ScheduleAt.get(workspaceId);
        long fireAt = computeL2FireAt(now, lastL2, current,
                genieConfig.getMemoryCoreL2DelayAfterL1Ms(),
                genieConfig.getMemoryCoreL2MinIntervalMs());
        l2ScheduleAt.put(workspaceId, fireAt);
        log.info("[MemoryCore][Pipeline] L2 计划触发 workspaceId={} fireAt={} (now+{}ms)",
                workspaceId, fireAt, genieConfig.getMemoryCoreL2DelayAfterL1Ms());
    }

    /**
     * L2 downward-only 计划时间计算（纯函数，供测试）。
     *
     * @param now            当前时间
     * @param lastL2         上次 L2 完成时间；null 表示从未跑过
     * @param currentScheduled 已存在的计划时间；null 表示无计划
     * @param delayAfterL1   L1 完成后延迟（毫秒）
     * @param minInterval    L2 最小间隔（毫秒）
     * @return 计划触发时间：{@code now+delayAfterL1} 与 {@code currentScheduled} 取更早（只降不升），
     *         且不得早于 {@code lastL2+minInterval}（下限）
     */
    static long computeL2FireAt(long now, Long lastL2, Long currentScheduled,
                                long delayAfterL1, long minInterval) {
        long minFloor = lastL2 != null ? lastL2 + minInterval : 0;
        long desired = Math.max(now + delayAfterL1, minFloor);
        return currentScheduled == null ? desired : Math.min(desired, currentScheduled);
    }

    /**
     * L2 定时器扫描（每 30s）：
     * <ul>
     *   <li><b>delay-after-l1</b>：计划时间到点触发；</li>
     *   <li><b>max-interval</b>：距上次 L2 超过 maxInterval 且会话仍活跃时保底触发（冷会话豁免 24h）。</li>
     * </ul>
     */
    private void scanL2Schedule() {
        long now = System.currentTimeMillis();
        // ① delay-after-l1 到点触发
        for (Map.Entry<String, Long> entry : l2ScheduleAt.entrySet()) {
            String workspaceId = entry.getKey();
            if (now >= entry.getValue() && l2Running.add(workspaceId)) {
                l2ScheduleAt.remove(workspaceId);
                try {
                    triggerL2(workspaceId);
                } finally {
                    l2Running.remove(workspaceId);
                }
            }
        }
        // ② max-interval 保底触发（冷会话豁免）
        long maxInterval = genieConfig.getMemoryCoreL2MaxIntervalMs();
        long activeWindow = genieConfig.getMemoryCoreSessionActiveWindowMs();
        for (Map.Entry<String, Long> entry : lastL2RunTime.entrySet()) {
            String workspaceId = entry.getKey();
            if (now - entry.getValue() < maxInterval) {
                continue;
            }
            Long lastActive = lastActiveAt.get(workspaceId);
            long inactive = lastActive != null ? now - lastActive : Long.MAX_VALUE;
            if (inactive >= activeWindow) {
                continue; // 冷会话：停止 L2 polling，等下次 L1 事件 re-arm
            }
            if (l2Running.add(workspaceId)) {
                try {
                    log.info("[MemoryCore][Pipeline] L2 max-interval 保底触发 workspaceId={} inactiveMs={}",
                            workspaceId, inactive);
                    triggerL2(workspaceId);
                } finally {
                    l2Running.remove(workspaceId);
                }
            }
        }
    }

    /**
     * 执行 L2（LLM 场景整合），成功后记录 lastL2RunTime 并尝试 L3。
     */
    private void triggerL2(String workspaceId) {
        CompletableFuture.runAsync(() -> {
            try {
                syncSceneAndPersona(workspaceId);
                lastL2RunTime.put(workspaceId, System.currentTimeMillis());
            } catch (Exception e) {
                log.warn("[MemoryCore][Pipeline] L2 执行失败 workspaceId={}: {}", workspaceId, e.getMessage());
            }
        });
    }

    /**
     * L1 失败重试（对齐 PR 4-D 错误恢复）：
     * cursor 不推进即消息留在 buffer，30s 后重试，最多 5 次；超过后等待下一条消息重新触发。
     *
     * <p>包内可见（package-private）仅供同包单测直接验证计数；生产调用方为 {@link #runL1}。
     */
    void scheduleL1Retry(String workspaceId, String sessionKey, String conversationId) {
        AtomicInteger counter = l1RetryCounts.computeIfAbsent(workspaceId, k -> new AtomicInteger(0));
        int maxRetries = Math.max(1, genieConfig.getMemoryCoreL1MaxRetries());
        int attempt = counter.incrementAndGet();
        if (attempt > maxRetries) {
            log.warn("[MemoryCore][Pipeline] L1 重试已达上限 {} 次，暂停 workspaceId={}，等待下一条消息重新触发",
                    maxRetries, workspaceId);
            l1RetryCounts.remove(workspaceId);
            return;
        }
        long delayMs = Math.max(1000, genieConfig.getMemoryCoreL1RetryDelayMs());
        log.warn("[MemoryCore][Pipeline] L1 重试 {}/{} workspaceId={} delay={}ms",
                attempt, maxRetries, workspaceId, delayMs);
        try {
            l1RetryScheduler.schedule(
                    () -> runL1(workspaceId, sessionKey, conversationId),
                    delayMs, TimeUnit.MILLISECONDS);
        } catch (Exception e) {
            log.warn("[MemoryCore][Pipeline] L1 重试调度失败 workspaceId={}: {}", workspaceId, e.getMessage());
        }
    }

    // ─────────────────────────── 测试状态访问器（包内可见） ───────────────────────────

    /** L1 当前重试次数（同包单测用）。 */
    int l1RetryCount(String workspaceId) {
        AtomicInteger c = l1RetryCounts.get(workspaceId);
        return c != null ? c.get() : 0;
    }

    /** L2 当前计划触发时间（同包单测用）。 */
    long l2ScheduledAt(String workspaceId) {
        Long t = l2ScheduleAt.get(workspaceId);
        return t != null ? t : 0;
    }

    /**
     * L2 场景整合 + L3 persona 触发（异步，LLM 调用不阻塞主线程）。
     */
    private void syncSceneAndPersona(String workspaceId) {
        try {
            List<MemoryRecordEntry> personas =
                    recordStore.listByType(workspaceId, MemoryRecordEntry.TYPE_PERSONA, 20);
            List<MemoryRecordEntry> episodics =
                    recordStore.listByType(workspaceId, MemoryRecordEntry.TYPE_EPISODIC, 20);
            String newMemoriesText = buildMemoriesText(personas, episodics);
            if (newMemoriesText.isBlank()) {
                return;
            }

            // L2：LLM 场景整合；返回值透出 PERSONA_UPDATE_REQUEST 信号
            boolean personaSignal = coreL2SceneGenerator.consolidate(workspaceId, newMemoriesText);

            // L3 触发决策（对齐 PersonaTrigger 五级，本版实现 P1 信号 / P2 冷启动 / P4 阈值 / P3 首场景）
            long since = checkpointManager.incrementPipelineState(
                    workspaceId, CheckpointManager.KEY_MEMORIES_SINCE_LAST_PERSONA,
                    personas.size() + episodics.size());
            boolean coldStart = !personas.isEmpty() && personaFileStore.read(workspaceId) == null;
            boolean firstScene = personaFileStore.read(workspaceId) != null
                    && sceneBlockStore.countScenes(workspaceId) == 1;
            boolean threshold = since >= Math.max(1, genieConfig.getMemoryCorePersonaTriggerEveryN());
            if (personaSignal || coldStart || firstScene || threshold) {
                if (threshold) {
                    checkpointManager.setPipelineState(
                            workspaceId, CheckpointManager.KEY_MEMORIES_SINCE_LAST_PERSONA, 0);
                }
                String personaMemoriesText = buildPersonaMemoriesText(personas);
                runL3(workspaceId, personaMemoriesText);
            }
        } catch (Exception e) {
            log.warn("[MemoryCore][Pipeline] L2/L3 同步失败 workspaceId={}: {}", workspaceId, e.getMessage());
        }
    }

    /**
     * L3 全局互斥（对齐 PR 4-D l3Running + l3Pending）：
     * L3 运行期间新触发只标记 pending，结束后自动重入队。
     */
    private void runL3(String workspaceId, String personaMemoriesText) {
        if (l3Running.compareAndSet(false, true)) {
            try {
                coreL3PersonaGenerator.generate(workspaceId, personaMemoriesText);
            } finally {
                l3Running.set(false);
                if (l3Pending.compareAndSet(true, false)) {
                    // 运行期间有新的 L3 请求 pending，重入队
                    List<MemoryRecordEntry> personas =
                            recordStore.listByType(workspaceId, MemoryRecordEntry.TYPE_PERSONA, 20);
                    String freshText = buildPersonaMemoriesText(personas);
                    if (!freshText.isBlank()) {
                        runL3(workspaceId, freshText);
                    }
                }
            }
        } else {
            l3Pending.set(true);
        }
    }

    // ─────────────────────────── 读取 ───────────────────────────

    /**
     * 把一批 L0 增量消息拼成 L1 提取输入（带 id/timestamp，对齐 Cookbook L1 prompt 格式）。
     */
    private String buildMessagesText(List<MemoryL0Conversation> messages) {
        StringBuilder sb = new StringBuilder();
        for (MemoryL0Conversation m : messages) {
            sb.append("[id=").append(m.recordId())
                    .append(", ts=").append(m.recordedAt()).append("]\n")
                    .append(m.role()).append(": ").append(m.messageText()).append("\n\n");
        }
        return sb.toString();
    }

    /**
     * 组装 L2 场景整合输入（episodic + persona 记忆，含 scene_name/priority）。
     *
     * @param personas   persona 记忆列表
     * @param episodics  episodic 记忆列表
     * @return 拼装后的文本；两者均为空时返回空串
     */
    private String buildMemoriesText(List<MemoryRecordEntry> personas,
                                     List<MemoryRecordEntry> episodics) {
        StringBuilder sb = new StringBuilder();
        for (MemoryRecordEntry m : episodics) {
            sb.append("[episodic|priority=").append(m.priority())
                    .append("|scene=").append(m.sceneName()).append("] ")
                    .append(m.content()).append("\n");
        }
        for (MemoryRecordEntry m : personas) {
            sb.append("[persona|priority=").append(m.priority())
                    .append("|scene=").append(m.sceneName()).append("] ")
                    .append(m.content()).append("\n");
        }
        return sb.toString();
    }

    /**
     * 组装 L3 persona 生成输入（仅 persona 记忆）。
     *
     * @param personas persona 记忆列表
     * @return 拼装后的文本；列表为空时返回空串
     */
    private String buildPersonaMemoriesText(List<MemoryRecordEntry> personas) {
        StringBuilder sb = new StringBuilder();
        for (MemoryRecordEntry m : personas) {
            sb.append("- [priority=").append(m.priority()).append("] ")
                    .append(m.content()).append("\n");
        }
        return sb.toString();
    }

    /**
     * stable 块：persona + scene-navigation。
     *
     * @param workspaceId 会话隔离键
     * @return 拼装后的 stable 块；无 persona 且无导航时返回空串
     */
    public String buildStableBlock(String workspaceId) {
        if (!active()) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        String persona = personaFileStore.read(workspaceId);
        if (persona != null && !persona.isBlank()) {
            sb.append("<user-persona>\n").append(persona).append("\n</user-persona>\n\n");
        }
        String nav = sceneBlockStore.buildNavigation(workspaceId);
        if (!nav.isBlank()) {
            sb.append("<scene-navigation>\n").append(nav).append("\n</scene-navigation>");
        }
        return sb.toString().trim();
    }

    /**
     * dynamic 块：AutoRecall + memory-tools-guide。
     *
     * @param workspaceId 会话隔离键
     * @param userText    当前用户输入，用于召回相关记忆
     * @return 拼装后的 dynamic 块；无召回结果时仅含工具指南
     */
    public String buildDynamicBlock(String workspaceId, String userText) {
        if (!active()) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        String recalled = autoRecall.recall(workspaceId, userText);
        if (!recalled.isBlank()) {
            sb.append("<relevant-memories>\n以下是当前对话召回的相关记忆，不代表当前任务进程，仅作为参考：\n")
                    .append(recalled)
                    .append("\n</relevant-memories>\n\n");
        }
        sb.append(buildToolsGuide());
        return sb.toString().trim();
    }

    /**
     * memory-tools-guide 注入块（对齐 PR 4-E）。
     *
     * <p>注入真实存在的记忆检索工具 {@code memory_search}（L1 结构化记忆）与
     * {@code conversation_search}（L0 原始对话），避免 LLM 幻觉调用不存在的工具。
     */
    private String buildToolsGuide() {
        return "<memory-tools-guide>\n"
                + "## 记忆工具调用指南\n"
                + "\n"
                + "上方注入的记忆片段已由系统自动召回；每条记忆后的 (引源: xxx) 标注其来源消息 ID，"
                + "表示该记忆可从原始对话下钻核实。当信息不足时，可主动调用以下工具获取更多细节：\n"
                + "\n"
                + "- **memory_search**：搜索结构化记忆（L1），适用于回忆用户偏好、历史事件节点、规则约束等关键信息；"
                + "可选参数 type（persona/episodic/instruction）与 scene_name 缩小范围。\n"
                + "- **conversation_search**：搜索原始对话（L0），适用于查找具体消息原文、时间线、上下文细节；"
                + "也可用于补充或校验 memory_search 的结果。\n"
                + "- **read_file**（Scene Navigation 中的路径）：当已定位到相关情境，且需要该场景的完整画像、"
                + "事件经过或阶段结论时使用。\n"
                + "\n"
                + "### 调用次数限制\n"
                + "每轮对话中，memory_search 与 conversation_search **合计最多调用 3 次**；"
                + "若多次检索仍无相关信息，说明该信息不在记忆中，请直接根据已有信息回复用户。\n"
                + "</memory-tools-guide>";
    }

    /**
     * core 链路是否启用。
     *
     * <p>P5 起 tencent_aligned 全量切换（无灰度），core 不再受该闸门控制，仅由 {@code core.enabled} 决定。
     */
    private boolean active() {
        return genieConfig.isMemoryCoreEnabled();
    }
}
