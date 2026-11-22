package com.jd.genie.agent.memory.offload;

import com.alibaba.fastjson.JSON;
import com.alibaba.fastjson.JSONObject;
import com.jd.genie.agent.memory.dto.OffloadEntry;
import com.jd.genie.agent.storage.StorageTemplate;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 上下文卸载存储：工具结果三形态落盘（对齐后端 offload storage.ts）。
 *
 * 目录约定（workspace 内相对路径）：
 * .memory/context-offload/{agentName}/
 *   state.json                    # PluginState 持久化
 *   offload-{sessionId}.jsonl     # L1 工具调用级摘要，每 session 独立
 *   refs/{toolCallId}-{iso}.md    # L0 工具结果原文
 *   mmds/{NNN}-{label}.mmd        # L2 Mermaid 画布（P2 起使用）
 *
 * 约束：
 * - L0 原文（writeRefMd）必须在内部 LLM 摘要之前落盘
 * - 同一 session 的 jsonl 写改经 {@link SessionSerialExecutor} 串行，保证行序
 * - 工具结果原文不入库，以 refs 相对路径经 jsonl（result_ref）
 *
 * @author axuan
 * @since 1.0.0
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class OffloadStorage {

    /** offload 根目录（workspace 内相对路径） */
    private static final String OFFLOAD_DIR = ".memory/context-offload";
    /** refs 文件名时间戳格式，如 20260803T100512 */
    private static final DateTimeFormatter REF_TS = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss");

    private final StorageTemplate storage;
    private final SessionSerialExecutor serialExecutor;

    /**
     * 写入 L0 工具原文到 refs/{toolCallId}-{iso}.md，返回相对路径。
     *
     * @param workspaceId 会话隔离键，不能为 null
     * @param agentName   offload agent 目录名，不能为 null
     * @param toolCallId  工具调用 ID，不能为 null
     * @param iso         refs 文件名时间戳，如 20260803T100512
     * @param fullResult  工具结果原文，可为 null（按空串存储）
     * @return 相对路径（如 .memory/context-offload/default/refs/toolu_01-20260803T100512.md）；
     *         写入失败返回 null
     */
    public String writeRefMd(String workspaceId, String agentName, String toolCallId,
                             String iso, String fullResult) {
        String fileName = sanitize(toolCallId) + "-" + iso + ".md";
        String refPath = baseDir(agentName) + "/refs/" + fileName;
        try {
            storage.writeFile(workspaceId, refPath, fullResult != null ? fullResult : "");
            log.info("[OffloadStorage] writeRefMd workspaceId={} ref={} chars={}",
                    workspaceId, refPath, fullResult != null ? fullResult.length() : 0);
            return refPath;
        } catch (Exception e) {
            log.warn("[OffloadStorage] writeRefMd 失败 workspaceId={} ref={}: {}",
                    workspaceId, refPath, e.getMessage());
            return null;
        }
    }

    /**
     * 追加 N 行到 offload-{sessionId}.jsonl（经串行队列，保证行序）。
     *
     * @param workspaceId 会话隔离键，不能为 null
     * @param agentName   offload agent 目录名，不能为 null
     * @param sessionId   会话隔离键（用于 jsonl 文件名），不能为 null
     * @param entries     待追加的条目列表，可为 null 或空（此时直接返回）
     */
    public void appendOffloadEntries(String workspaceId, String agentName, String sessionId,
                                     List<OffloadEntry> entries) {
        if (entries == null || entries.isEmpty()) {
            return;
        }
        String jsonlPath = jsonlPath(agentName, sessionId);
        for (OffloadEntry entry : entries) {
            String line = JSON.toJSONString(entry);
            serialExecutor.submit(sessionId, () -> {
                try {
                    storage.appendLine(workspaceId, jsonlPath, line);
                } catch (Exception e) {
                    log.warn("[OffloadStorage] appendOffloadEntries 失败 workspaceId={} jsonl={}: {}",
                            workspaceId, jsonlPath, e.getMessage());
                }
            });
        }
    }

    /**
     * 回写某 toolCallId 对应条目的 summary/score（L1 摘要完成后调用）。
     *
     * <p>v7 P2 起 offload 条目 node_id=null（L2 触发键），此处按 tool_call_id 匹配。
     * read-modify-write 整体放入串行队列，与 append 同序，避免并发覆盖。
     *
     * @param workspaceId 会话隔离键，不能为 null
     * @param agentName   offload agent 目录名，不能为 null
     * @param sessionId   会话隔离键，不能为 null
     * @param toolCallId  工具调用 ID，不能为 null 或空白
     * @param summary     摘要内容，可为 null（表示不更新）
     * @param score       相关度评分，可为 null（表示不更新）
     */
    public void updateSummaryByToolCallId(String workspaceId, String agentName, String sessionId,
                                          String toolCallId, String summary, Integer score) {
        if (StringUtils.isBlank(toolCallId)) {
            return;
        }
        String jsonlPath = jsonlPath(agentName, sessionId);
        serialExecutor.submit(sessionId, () -> {
            try {
                List<OffloadEntry> entries = readOffloadEntries(workspaceId, agentName, sessionId);
                if (entries.isEmpty()) {
                    return;
                }
                boolean changed = false;
                for (OffloadEntry entry : entries) {
                    if (toolCallId.equals(entry.getToolCallId())) {
                        if (summary != null) {
                            entry.setSummary(summary);
                        }
                        if (score != null) {
                            entry.setScore(score);
                        }
                        entry.setStatus(OffloadEntry.STATUS_OFFLOADED);
                        changed = true;
                    }
                }
                if (changed) {
                    storage.writeFile(workspaceId, jsonlPath, toJsonl(entries));
                }
            } catch (Exception e) {
                log.warn("[OffloadStorage] updateSummaryByToolCallId 失败 workspaceId={} jsonl={}: {}",
                        workspaceId, jsonlPath, e.getMessage());
            }
        });
    }

    /**
     * 同步读取全部 offload 条目。
     *
     * @param workspaceId 会话隔离键，不能为 null
     * @param agentName   offload agent 目录名，不能为 null
     * @param sessionId   会话隔离键，不能为 null
     * @return 全部条目；文件不存在或为空时返回空列表，损坏行自动跳过
     */
    public List<OffloadEntry> readOffloadEntries(String workspaceId, String agentName, String sessionId) {
        String content = storage.readFile(workspaceId, jsonlPath(agentName, sessionId));
        if (StringUtils.isBlank(content)) {
            return Collections.emptyList();
        }
        List<OffloadEntry> result = new ArrayList<>();
        for (String line : content.split("\n")) {
            line = line.trim();
            if (line.isEmpty()) {
                continue;
            }
            try {
                result.add(JSON.parseObject(line, OffloadEntry.class));
            } catch (Exception e) {
                log.debug("[OffloadStorage] skip malformed offload line: {}", e.getMessage());
            }
        }
        return result;
    }

    // ---------- v7 P2：L2 无限画布（mmd 读写 + state.json 持久化） ----------

    /**
     * 全量覆盖 offload 条目（L2 backfill node_id 后回写）。
     *
     * @param workspaceId 会话隔离键，不能为 null
     * @param agentName   offload agent 目录名，不能为 null
     * @param sessionId   会话隔离键，不能为 null
     * @param entries     待覆盖的条目列表，可为 null（此时直接返回）
     */
    public void rewriteOffloadEntries(String workspaceId, String agentName, String sessionId,
                                      List<OffloadEntry> entries) {
        if (entries == null) {
            return;
        }
        String jsonlPath = jsonlPath(agentName, sessionId);
        serialExecutor.submit(sessionId, () -> {
            try {
                storage.writeFile(workspaceId, jsonlPath, toJsonl(entries));
            } catch (Exception e) {
                log.warn("[OffloadStorage] rewriteOffloadEntries 失败 workspaceId={} jsonl={}: {}",
                        workspaceId, jsonlPath, e.getMessage());
            }
        });
    }

    /**
     * 读取 mmd 画布文件内容；不存在返回 null。
     *
     * @param workspaceId 会话隔离键，不能为 null
     * @param agentName   offload agent 目录名，不能为 null
     * @param mmdFile     mmd 文件名（{@code NNN-label.mmd}），可为 null 或空白
     * @return 画布内容；文件不存在时为 null
     */
    public String readMmd(String workspaceId, String agentName, String mmdFile) {
        if (StringUtils.isBlank(mmdFile)) {
            return null;
        }
        return storage.readFile(workspaceId, mmdsDir(agentName) + "/" + mmdFile);
    }

    /**
     * 写入/覆盖 mmd 画布文件。
     *
     * @param workspaceId 会话隔离键，不能为 null
     * @param agentName   offload agent 目录名，不能为 null
     * @param mmdFile     mmd 文件名，可为 null 或空白（此时直接返回）
     * @param content     画布内容，可为 null（按空串写入）
     */
    public void writeMmd(String workspaceId, String agentName, String mmdFile, String content) {
        if (StringUtils.isBlank(mmdFile)) {
            return;
        }
        storage.writeFile(workspaceId, mmdsDir(agentName) + "/" + mmdFile,
                content != null ? content : "");
    }

    /**
     * 读取 state.json（持久化的 PluginState 核心字段）。
     *
     * <p>StorageTemplate 无 list 目录能力，历史 mmd 列表通过 state.json 的 mmdIndex 重建。
     *
     * @param workspaceId 会话隔离键，不能为 null
     * @param agentName   offload agent 目录名，不能为 null
     * @return state.json 内容对象；文件不存在或解析失败时返回空对象
     */
    public JSONObject readState(String workspaceId, String agentName) {
        String content = storage.readFile(workspaceId, statePath(agentName));
        if (StringUtils.isBlank(content)) {
            return new JSONObject();
        }
        try {
            return JSON.parseObject(content);
        } catch (Exception e) {
            log.warn("[OffloadStorage] state.json 解析失败 workspaceId={}: {}", workspaceId, e.getMessage());
            return new JSONObject();
        }
    }

    /**
     * 写入 state.json。
     *
     * @param workspaceId 会话隔离键，不能为 null
     * @param agentName   offload agent 目录名，不能为 null
     * @param state       待写入的状态对象，可为 null（按空对象写入）
     */
    public void writeState(String workspaceId, String agentName, JSONObject state) {
        storage.writeFile(workspaceId, statePath(agentName),
                state != null ? state.toJSONString() : "{}");
    }

    /**
     * 从 state.json 重建历史 mmd 元数据（filename → taskGoal）。
     *
     * @param workspaceId 会话隔离键，不能为 null
     * @param agentName   offload agent 目录名，不能为 null
     * @return filename → taskGoal 映射；无索引时返回空 Map
     */
    public Map<String, String> readMmdIndex(String workspaceId, String agentName) {
        JSONObject state = readState(workspaceId, agentName);
        JSONObject index = state.getJSONObject("mmdIndex");
        if (index == null || index.isEmpty()) {
            return Collections.emptyMap();
        }
        Map<String, String> result = new LinkedHashMap<>();
        for (String key : index.keySet()) {
            result.put(key, index.getString(key));
        }
        return result;
    }

    /**
     * 将活跃 mmd + 序号计数器 + mmd 索引写入 state.json。
     *
     * @param workspaceId         会话隔离键，不能为 null
     * @param agentName           offload agent 目录名，不能为 null
     * @param activeMmdFile       当前活跃 mmd 文件名，可为 null
     * @param activeMmdLabel      当前活跃 mmd 的 label，可为 null
     * @param mmdCounter          mmd 序号计数器
     * @param mmdIndex            filename → taskGoal 映射，可为 null
     * @param l15BoundaryEntryCount L1.5 判定时的 offload 条目边界
     */
    public void persistCanvasState(String workspaceId, String agentName, String activeMmdFile,
                                   String activeMmdLabel, int mmdCounter, Map<String, String> mmdIndex,
                                   int l15BoundaryEntryCount) {
        JSONObject state = readState(workspaceId, agentName);
        if (StringUtils.isNotBlank(activeMmdFile)) {
            state.put("activeMmdFile", activeMmdFile);
        } else {
            state.remove("activeMmdFile");
        }
        if (StringUtils.isNotBlank(activeMmdLabel)) {
            state.put("activeMmdLabel", activeMmdLabel);
        } else {
            state.remove("activeMmdLabel");
        }
        state.put("mmdCounter", mmdCounter);
        if (mmdIndex != null && !mmdIndex.isEmpty()) {
            state.put("mmdIndex", mmdIndex);
        }
        state.put("l15BoundaryEntryCount", l15BoundaryEntryCount);
        writeState(workspaceId, agentName, state);
    }

    private String mmdsDir(String agentName) {
        return baseDir(agentName) + "/mmds";
    }

    private String statePath(String agentName) {
        return baseDir(agentName) + "/state.json";
    }

    private String jsonlPath(String agentName, String sessionId) {
        return baseDir(agentName) + "/offload-" + sessionId + ".jsonl";
    }

    private String baseDir(String agentName) {
        return OFFLOAD_DIR + "/" + (StringUtils.isBlank(agentName) ? "default" : agentName);
    }

    private static String toJsonl(List<OffloadEntry> entries) {
        StringBuilder sb = new StringBuilder();
        for (OffloadEntry entry : entries) {
            if (sb.length() > 0) {
                sb.append('\n');
            }
            sb.append(JSON.toJSONString(entry));
        }
        return sb.toString();
    }

    /**
     * 时间戳文件名片断，如 20260803T100512
     */
    public static String refTimestamp() {
        return REF_TS.format(LocalDateTime.now());
    }

    /**
     * 净化 toolCallId 为安全的文件名片段（非法字符替换为下划线）。
     *
     * @param toolCallId 工具调用 ID，可为 null 或空白
     * @return 净化后的文件名片段；为空时返回带时间戳的 {@code tool_{ts}}
     */
    private static String sanitize(String toolCallId) {
        if (StringUtils.isBlank(toolCallId)) {
            return "tool_" + System.currentTimeMillis();
        }
        return toolCallId.replaceAll("[^a-zA-Z0-9_-]", "_");
    }
}