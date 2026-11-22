package com.jd.genie.agent.memory.core.record;

import com.alibaba.fastjson.JSON;
import com.alibaba.fastjson.JSONArray;
import com.alibaba.fastjson.JSONObject;
import com.jd.genie.agent.llm.LLM;
import com.jd.genie.agent.memory.core.llm.CorePrompts;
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
import java.util.UUID;

/**
 * core-L1 情境切分 + 三类记忆提取（对齐 Cookbook §P4-A / v7 §7.3）。
 *
 * <p>一次 LLM 完成：情境切分 + persona/episodic/instruction 抽取，
 * 结果经 {@link MemoryRecordStore} 写入数据本体（本地 SQLite / 线上文件 JSONL），
 * 检索索引由 {@link L1Deduper} 内同步到 {@link MemoryVectorStore}。
 *
 * <p>去重：候选检索 + LLM dedup（store/update/merge/skip）由 {@link L1Deduper} 完成。
 *
 * @author axuan
 * @since 1.0.0
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class CoreL1Extractor {

    private final MemoryLlmClient memoryLlmClient;
    private final MemoryRecordStore recordStore;
    private final L1Deduper l1Deduper;

    /**
     * 对一批新消息执行 L1 提取。
     *
     * @param workspaceId        会话隔离键（同时用于数据本体写入），不能为 null
     * @param previousSceneName  上一情境名；可为 {@code null}
     * @param backgroundText     背景消息（仅供理解，严禁提取）
     * @param newMessagesText    待提取新消息（带 id/timestamp）；为空白时直接返回空结果
     * @param conversationId     对话 ID
     * @return 提取结果（新增记忆数 + 最后情境名）；无法解析输出时保存数为 0
     */
    public ExtractResult extract(String workspaceId, String previousSceneName, String backgroundText,
                                 String newMessagesText, String conversationId) {
        if (StringUtils.isBlank(newMessagesText)) {
            return new ExtractResult(0, previousSceneName);
        }
        LLM llm = memoryLlmClient.createFor(MemoryLlmTask.L1);
        String userPrompt = CorePrompts.buildL1UserPrompt(previousSceneName, backgroundText, newMessagesText);
        String output = memoryLlmClient.ask(llm, userPrompt);
        if (StringUtils.isBlank(output)) {
            log.warn("[MemoryCore][L1] LLM 无输出 workspaceId={}", workspaceId);
            return new ExtractResult(0, previousSceneName);
        }

        List<SceneMemoryBlock> blocks = parseOutput(output);
        int saved = 0;
        String lastScene = previousSceneName;
        for (SceneMemoryBlock block : blocks) {
            String sceneName = StringUtils.defaultIfBlank(block.sceneName(), lastScene);
            for (SceneMemoryBlock.Memory mem : block.memories()) {
                if (!isValidType(mem.type()) || StringUtils.isBlank(mem.content())) {
                    continue;
                }
                String recordId = "l1_" + UUID.randomUUID().toString().replace("-", "");
                L1Deduper.ActionResult result = l1Deduper.process(
                        workspaceId, recordId, mem.content(), mem.type(),
                        normalizePriority(mem.priority(), mem.type()),
                        sceneName, conversationId,
                        mem.sourceMessageIds(), extractTimeStamps(mem.metadata()));
                if (!"skip".equals(result.action()) && result.affectedRecords() > 0) {
                    saved++;
                }
            }
            if (block.sceneName() != null && !block.sceneName().isBlank()) {
                lastScene = block.sceneName();
            }
        }
        log.info("[MemoryCore][L1] 提取完成 workspaceId={} scenes={} memories={} provider={} l1={}",
                workspaceId, blocks.size(), saved, recordStore.provider(), recordStore.countL1(workspaceId));
        return new ExtractResult(saved, lastScene);
    }

    // ─────────────────────────── 解析 ───────────────────────────

    private List<SceneMemoryBlock> parseOutput(String output) {
        List<SceneMemoryBlock> blocks = new ArrayList<>();
        String cleaned = stripCodeFence(output.trim());
        JSONArray array = null;
        try {
            Object parsed = JSON.parse(cleaned);
            if (parsed instanceof JSONArray a) {
                array = a;
            }
        } catch (Exception e) {
            String inner = extractInnerJson(cleaned);
            if (inner != null) {
                try {
                    Object parsed = JSON.parse(inner);
                    if (parsed instanceof JSONArray a) {
                        array = a;
                    }
                } catch (Exception ignored) {
                    // fall through
                }
            }
        }
        if (array == null) {
            log.warn("[MemoryCore][L1] 无法解析输出: {}", StringUtils.abbreviate(output, 200));
            return blocks;
        }
        for (int i = 0; i < array.size(); i++) {
            JSONObject obj = array.getJSONObject(i);
            if (obj == null) {
                continue;
            }
            String sceneName = obj.getString("scene_name");
            List<SceneMemoryBlock.Memory> memories = new ArrayList<>();
            JSONArray memArr = obj.getJSONArray("memories");
            if (memArr != null) {
                for (int j = 0; j < memArr.size(); j++) {
                    JSONObject m = memArr.getJSONObject(j);
                    if (m == null) {
                        continue;
                    }
                    memories.add(new SceneMemoryBlock.Memory(
                            m.getString("content"),
                            m.getString("type"),
                            m.getInteger("priority"),
                            m.getJSONArray("source_message_ids") != null
                                    ? m.getJSONArray("source_message_ids").toJavaList(String.class)
                                    : List.of(),
                            m.getJSONObject("metadata") != null ? m.getJSONObject("metadata") : new JSONObject()));
                }
            }
            blocks.add(new SceneMemoryBlock(sceneName, memories));
        }
        return blocks;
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

    private String extractInnerJson(String s) {
        int start = s.indexOf('[');
        int end = s.lastIndexOf(']');
        if (start >= 0 && end > start) {
            return s.substring(start, end + 1);
        }
        return null;
    }

    // ─────────────────────────── 工具 ───────────────────────────

    private boolean isValidType(String type) {
        return MemoryRecordEntry.TYPE_PERSONA.equals(type)
                || MemoryRecordEntry.TYPE_EPISODIC.equals(type)
                || MemoryRecordEntry.TYPE_INSTRUCTION.equals(type);
    }

    private int normalizePriority(Integer priority, String type) {
        int p = priority != null ? priority : 60;
        if (MemoryRecordEntry.TYPE_INSTRUCTION.equals(type) && p < 0) {
            return 100;
        }
        return Math.max(0, Math.min(100, p));
    }

    private List<String> extractTimeStamps(JSONObject metadata) {
        if (metadata == null) {
            return List.of();
        }
        List<String> ts = new ArrayList<>();
        if (metadata.containsKey("activity_start_time")) {
            ts.add(String.valueOf(metadata.get("activity_start_time")));
        }
        if (metadata.containsKey("activity_end_time")) {
            ts.add(String.valueOf(metadata.get("activity_end_time")));
        }
        return ts;
    }

    /** 单情境 + 其内记忆。 */
    public record SceneMemoryBlock(String sceneName, List<Memory> memories) {

        public record Memory(String content, String type, Integer priority,
                             List<String> sourceMessageIds, JSONObject metadata) {
        }
    }

    /** 一次 L1 提取的结果：新增记忆数 + 最后情境名（供 checkpoint 记录）。 */
    public record ExtractResult(int saved, String lastSceneName) {
    }
}
