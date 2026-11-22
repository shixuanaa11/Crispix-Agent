package com.jd.genie.agent.memory.core.record;

import com.alibaba.fastjson.JSON;
import com.alibaba.fastjson.JSONArray;
import com.alibaba.fastjson.JSONObject;
import com.jd.genie.agent.memory.core.llm.CorePrompts;
import com.jd.genie.agent.memory.core.store.model.MemoryHit;
import com.jd.genie.agent.memory.core.store.model.MemoryRecordEntry;
import com.jd.genie.agent.memory.core.store.record.MemoryRecordStore;
import com.jd.genie.agent.memory.core.store.retrieve.MemoryVectorStore;
import com.jd.genie.agent.memory.llm.MemoryLlmClient;
import com.jd.genie.agent.memory.llm.MemoryLlmTask;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;

/**
 * core-L1 去重（LLM 四分类，对齐 Cookbook §P4-A / l1-dedup.ts）。
 *
 * <p>对每条新提取记忆：检索候选池（走 {@link MemoryVectorStore}），候选非空时调 LLM 判定
 * {@code store / update / skip / merge}，随后按动作执行：
 * <ul>
 *   <li><b>store</b>：新记忆写入数据本体（{@link MemoryRecordStore}）+ 检索索引
 *       （{@link MemoryVectorStore#upsert}）；</li>
 *   <li><b>update</b>：新记忆覆盖 target_ids 中的旧记忆（数据本体 + 检索索引）；</li>
 *   <li><b>merge</b>：target_ids 合并为 merged_content（主记忆保留 + 其余删除）；</li>
 *   <li><b>skip</b>：忽略新记忆。</li>
 * </ul>
 *
 * <p>P3 起：候选检索与数据写入均走抽象，本地/线上双实现切换。
 *
 * @author axuan
 * @since 1.0.0
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class L1Deduper {

    private final MemoryLlmClient memoryLlmClient;
    private final MemoryRecordStore recordStore;
    private final MemoryVectorStore memoryVectorStore;

    /**
     * 对一条新记忆执行去重并落地。
     *
     * @param workspaceId      会话隔离键，不能为 null
     * @param recordId         新记忆预生成 record_id
     * @param content          新记忆内容
     * @param type             新记忆类型（persona / episodic / instruction）
     * @param priority         新记忆优先级（0-100）
     * @param sceneName        新记忆所属情境
     * @param conversationId   对话 ID
     * @param sourceMessageIds 来源消息 ID
     * @param timestamps       时间戳数组
     * @return 动作结果（action + 受影响记忆数）
     */
    public ActionResult process(String workspaceId, String recordId, String content, String type,
                                int priority, String sceneName, String conversationId,
                                List<String> sourceMessageIds, List<String> timestamps) {
        // 候选检索（检索层抽象，FTS / 向量库 top5）
        List<MemoryRecordEntry> candidates =
                toCandidates(memoryVectorStore.search(workspaceId, content, 5));
        if (candidates.isEmpty()) {
            // 无候选：直接 store
            return doStore(workspaceId, recordId, content, type, priority, sceneName, conversationId,
                    sourceMessageIds, timestamps);
        }

        String output = memoryLlmClient.ask(MemoryLlmTask.L1,
                CorePrompts.buildL1DedupUserPrompt(recordId, formatNewMemory(content, type, priority), candidates));
        if (StringUtils.isBlank(output)) {
            // LLM 无输出：保守策略 → store（数据不丢，宁多勿缺）
            log.warn("[MemoryCore][Dedup] LLM 无输出，回退 store recordId={}", recordId);
            return doStore(workspaceId, recordId, content, type, priority, sceneName, conversationId,
                    sourceMessageIds, timestamps);
        }
        JSONObject decision = parseDecision(output);
        String action = decision != null
                ? StringUtils.defaultIfBlank(decision.getString("action"), "store").trim().toLowerCase()
                : "store";
        List<String> targetIds = decision != null
                ? parseStringList(decision.getJSONArray("target_ids"))
                : List.of();

        switch (action) {
            case "update" -> {
                if (!targetIds.isEmpty()) {
                    boolean ok = updateMemory(workspaceId, targetIds.get(0), content, type, priority, sourceMessageIds);
                    if (ok) {
                        log.info("[MemoryCore][Dedup] update recordId={} target={}", recordId, targetIds.get(0));
                        return new ActionResult("update", 1);
                    }
                }
                return doStore(workspaceId, recordId, content, type, priority, sceneName, conversationId,
                        sourceMessageIds, timestamps);
            }
            case "merge" -> {
                if (!targetIds.isEmpty()) {
                    String mergedContent = decision.getString("merged_content");
                    String mergedType = StringUtils.defaultIfBlank(decision.getString("merged_type"), type);
                    int mergedPriority = decision.getIntValue("merged_priority");
                    if (mergedPriority <= 0) {
                        mergedPriority = priority;
                    }
                    List<String> mergedTimestamps = decision.getJSONArray("merged_timestamps") != null
                            ? parseStringList(decision.getJSONArray("merged_timestamps"))
                            : timestamps;
                    boolean ok = mergeMemory(workspaceId, targetIds.get(0), targetIds,
                            mergedContent != null ? mergedContent : content,
                            mergedType, mergedPriority, mergedTimestamps);
                    if (ok) {
                        log.info("[MemoryCore][Dedup] merge recordId={} targets={}", recordId, targetIds);
                        return new ActionResult("merge", targetIds.size());
                    }
                }
                return doStore(workspaceId, recordId, content, type, priority, sceneName, conversationId,
                        sourceMessageIds, timestamps);
            }
            case "skip" -> {
                log.info("[MemoryCore][Dedup] skip recordId={} targets={}", recordId, targetIds);
                return new ActionResult("skip", 0);
            }
            default -> {
                return doStore(workspaceId, recordId, content, type, priority, sceneName, conversationId,
                        sourceMessageIds, timestamps);
            }
        }
    }

    private ActionResult doStore(String workspaceId, String recordId, String content, String type, int priority,
                                 String sceneName, String conversationId,
                                 List<String> sourceMessageIds, List<String> timestamps) {
        long now = System.currentTimeMillis();
        String id = recordStore.insertL1(workspaceId, new MemoryRecordEntry(
                recordId, content, type, priority, sceneName, conversationId,
                sourceMessageIds, timestamps, now, now));
        if (id != null) {
            syncIndex(workspaceId, recordId, content, type, priority, sceneName, conversationId,
                    sourceMessageIds, timestamps, now, now);
            log.debug("[MemoryCore][Dedup] store recordId={}", recordId);
            return new ActionResult("store", 1);
        }
        return new ActionResult("store", 0);
    }

    /** update：数据本体 + 检索索引覆盖写。 */
    private boolean updateMemory(String workspaceId, String recordId, String content, String type, int priority,
                                 List<String> sourceMessageIds) {
        long now = System.currentTimeMillis();
        boolean ok = recordStore.updateL1(workspaceId, recordId, content, type, priority, sourceMessageIds);
        if (ok) {
            syncIndex(workspaceId, recordId, content, type, priority, null, null,
                    sourceMessageIds, null, 0, now);
        }
        return ok;
    }

    /** merge：数据本体合并 + 主记忆检索索引覆盖写。 */
    private boolean mergeMemory(String workspaceId, String primaryId, List<String> mergedIds, String content,
                                String type, int priority, List<String> timestamps) {
        long now = System.currentTimeMillis();
        boolean ok = recordStore.mergeL1(workspaceId, primaryId, mergedIds, content, type, priority, timestamps);
        if (ok) {
            syncIndex(workspaceId, primaryId, content, type, priority, null, null,
                    null, timestamps, 0, now);
        }
        return ok;
    }

    /**
     * 检索索引同步（按 provider 差异化）：
     * <ul>
     *   <li>单库免双写模式（provider=sqlite / pgvector）：{@code recordStore} 的数据方法本身已同步
     *       检索索引（sqlite 为 FTS，pgvector 为同表向量列），无需再写检索索引（避免重复写入）；</li>
*   <li>线上模式（provider=vikingdb）：{@code recordStore} 只写数据本体文件，
 *       需显式同步向量库检索索引。</li>
     * </ul>
     */
    private void syncIndex(String workspaceId, String recordId, String content, String type, int priority,
                           String sceneName, String conversationId, List<String> sourceMessageIds,
                           List<String> timestamps, long createdAt, long updatedAt) {
        if (isSingleStore(recordStore.provider())) {
            return;
        }
        memoryVectorStore.upsert(workspaceId, type, content, meta(recordId, priority, sceneName,
                conversationId, sourceMessageIds, timestamps, createdAt, updatedAt));
    }

    /** 单库免双写 provider 判定（数据方法本身已同步检索索引）。 */
    private static boolean isSingleStore(String provider) {
        return "sqlite".equals(provider) || "pgvector".equals(provider);
    }

    private static java.util.Map<String, Object> meta(String recordId, int priority, String sceneName,
                                                      String conversationId, List<String> sourceMessageIds,
                                                      List<String> timestamps, long createdAt, long updatedAt) {
        java.util.Map<String, Object> m = new java.util.HashMap<>();
        m.put("recordId", recordId);
        m.put("priority", priority);
        if (sceneName != null) {
            m.put("sceneName", sceneName);
        }
        if (conversationId != null) {
            m.put("conversationId", conversationId);
        }
        if (sourceMessageIds != null) {
            m.put("sourceMessageIds", sourceMessageIds);
        }
        if (timestamps != null) {
            m.put("timestamps", timestamps);
        }
        m.put("createdAt", createdAt);
        m.put("updatedAt", updatedAt);
        return m;
    }

    /** 把检索命中（MemoryHit）转成候选（MemoryRecord），供去重 prompt 使用。 */
    private List<MemoryRecordEntry> toCandidates(List<MemoryHit> hits) {
        List<MemoryRecordEntry> result = new ArrayList<>();
        if (hits == null) {
            return result;
        }
        for (MemoryHit h : hits) {
            if (h.content() == null || h.content().isBlank()) {
                continue;
            }
            result.add(new MemoryRecordEntry(
                    h.recordId(), h.content(), h.type(), h.priority(), h.sceneName(), null,
                    h.sourceMessageIds(), List.of(), 0, 0));
        }
        return result;
    }

    private JSONObject parseDecision(String output) {
        String cleaned = stripCodeFence(output.trim());
        try {
            Object parsed = JSON.parse(cleaned);
            if (parsed instanceof JSONObject o) {
                return o;
            }
        } catch (Exception e) {
            // fall through
        }
        // 兼容数组包装 [ {...} ]
        try {
            Object parsed = JSON.parse(cleaned);
            if (parsed instanceof JSONArray a && !a.isEmpty()) {
                return a.getJSONObject(0);
            }
        } catch (Exception ignored) {
            // fall through
        }
        log.warn("[MemoryCore][Dedup] 无法解析输出: {}", StringUtils.abbreviate(output, 200));
        return null;
    }

    private List<String> parseStringList(JSONArray arr) {
        if (arr == null) {
            return List.of();
        }
        return arr.toJavaList(String.class);
    }

    private String formatNewMemory(String content, String type, int priority) {
        return "type=" + type + " | priority=" + priority + " | content=" + content;
    }

    private String stripCodeFence(String s) {
        String t = s.trim();
        if (t.startsWith("```")) {
            int firstNl = t.indexOf('\n');
            if (firstNl >= 0) {
                t = t.substring(firstNl + 1);
            }
        }
        if (t.endsWith("```")) {
            t = t.substring(0, t.length() - 3);
        }
        return t.trim();
    }

    /** 去重动作结果。 */
    public record ActionResult(String action, int affectedRecords) {
    }
}
