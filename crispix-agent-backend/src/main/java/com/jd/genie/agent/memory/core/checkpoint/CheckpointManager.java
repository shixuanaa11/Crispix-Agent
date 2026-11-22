package com.jd.genie.agent.memory.core.checkpoint;

import com.alibaba.fastjson.JSON;
import com.alibaba.fastjson.JSONObject;
import com.jd.genie.agent.storage.StorageTemplate;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;

/**
 * core 记忆 Split-State Checkpoint（对齐 v7 §7.7 / Cookbook §Checkpoint Split-State）。
 *
 * <p>文件：{@code .memory/memory-core/.metadata/checkpoint.json}，分两个命名空间：
 * <ul>
 *   <li><b>runner_states</b>：按 sessionKey 存 {@code l0_message_cursor} / {@code l1_extraction_cursor} / {@code last_scene_name}；</li>
 *   <li><b>pipeline_states</b>：调度状态（conversation_count、last_extraction_time、plugin_start_timestamp …）。</li>
 * </ul>
 *
 * <p>原子捕获（防 split-brain）：{@code synchronized} 串行 + tmp 文件 + ATOMIC_MOVE 整文件替换；
 * 冷启动 {@code plugin_start_timestamp} 防历史消息全量灌入。
 *
 * <p>访问安全：低频写（agent_end 级别），每次读-改-写整文件，性能足够。
 *
 * @author axuan
 * @since 1.0.0
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class CheckpointManager {

    private static final String CHECKPOINT_REL_PATH = ".memory/memory-core/.metadata/checkpoint.json";
    private static final String RUNNER_STATES = "runner_states";
    private static final String PIPELINE_STATES = "pipeline_states";

    /** pipeline_states 固定键：累计拆批消息数（用于触发 L1） */
    public static final String KEY_CONVERSATION_COUNT = "conversation_count";
    /** pipeline_states 固定键：上次 L1 提取时间戳（毫秒） */
    public static final String KEY_LAST_EXTRACTION_TIME = "last_extraction_time";
    /** pipeline_states 固定键：冷启动时间戳（毫秒），防历史消息全量灌入 */
    public static final String KEY_PLUGIN_START_TIMESTAMP = "plugin_start_timestamp";
    /** pipeline_states 固定键：warm-up 触发阈值（1→2→4→8→N） */
    public static final String KEY_WARMUP_THRESHOLD = "warmup_threshold";
    /** pipeline_states 固定键：距上次 persona 生成新增的记忆数 */
    public static final String KEY_MEMORIES_SINCE_LAST_PERSONA = "memories_since_last_persona";

    private final StorageTemplate workspaceStorage;

    // ─────────────────────────── Runner States ───────────────────────────

    /**
     * 原子更新某个 session 的 runner state（只更新非 null 字段）。
     *
     * @param workspaceId  会话隔离键；为 null 时直接返回
     * @param sessionKey   会话标识；为 null 时直接返回
     * @param l0Cursor     L0 消息游标 s；为 null 表示不更新
     * @param l1Cursor     L1 提取游标；为 null 表示不更新
     * @param lastSceneName 最后情境名；为 null 表示不更新
     */
    public synchronized void updateRunnerState(String workspaceId, String sessionKey,
                                               Long l0Cursor, Long l1Cursor, String lastSceneName) {
        if (workspaceId == null || sessionKey == null) {
            return;
        }
        JSONObject root = read(workspaceId);
        JSONObject runner = root.getJSONObject(RUNNER_STATES);
        if (runner == null) {
            runner = new JSONObject();
            root.put(RUNNER_STATES, runner);
        }
        JSONObject rs = runner.getJSONObject(sessionKey);
        if (rs == null) {
            rs = new JSONObject();
            runner.put(sessionKey, rs);
        }
        if (l0Cursor != null) {
            rs.put("l0_message_cursor", l0Cursor);
        }
        if (l1Cursor != null) {
            rs.put("l1_extraction_cursor", l1Cursor);
        }
        if (lastSceneName != null) {
            rs.put("last_scene_name", lastSceneName);
        }
        write(workspaceId, root);
    }

    /**
     * 读取 session 的 runner state。
     *
     * @param workspaceId 会话隔离键；为 null 时返回 {@code null}
     * @param sessionKey  会话标识；为 null 时返回 {@code null}
     * @return runner 状态；该 session 不存在时返回 {@code null}
     */
    public synchronized RunnerState getRunnerState(String workspaceId, String sessionKey) {
        if (workspaceId == null || sessionKey == null) {
            return null;
        }
        JSONObject root = read(workspaceId);
        JSONObject runner = root.getJSONObject(RUNNER_STATES);
        JSONObject rs = runner != null ? runner.getJSONObject(sessionKey) : null;
        if (rs == null) {
            return null;
        }
        return new RunnerState(
                rs.getLongValue("l0_message_cursor"),
                rs.getLongValue("l1_extraction_cursor"),
                rs.getString("last_scene_name"));
    }

    // ─────────────────────────── Pipeline States ───────────────────────────

    /**
     * 原子设置 pipeline 状态（原子自增等请用 {@link #incrementPipelineState}）。
     *
     * @param workspaceId 会话隔离键；为 null 时直接返回
     * @param key         状态键；为 null 时直接返回
     * @param value       状态值（数值或字符串）
     */
    public synchronized void setPipelineState(String workspaceId, String key, Object value) {
        if (workspaceId == null || key == null) {
            return;
        }
        JSONObject root = read(workspaceId);
        JSONObject ps = root.getJSONObject(PIPELINE_STATES);
        if (ps == null) {
            ps = new JSONObject();
            root.put(PIPELINE_STATES, ps);
        }
        ps.put(key, value);
        write(workspaceId, root);
    }

    /**
     * 原子自增 pipeline 数值状态（不存在则从 0 起）。
     *
     * @param workspaceId 会话隔离键；为 null 时直接返回 0
     * @param key         状态键
     * @param delta       自增步长（可为负）
     * @return 自增后的新值
     */
    public synchronized long incrementPipelineState(String workspaceId, String key, long delta) {
        JSONObject root = read(workspaceId);
        JSONObject ps = root.getJSONObject(PIPELINE_STATES);
        if (ps == null) {
            ps = new JSONObject();
            root.put(PIPELINE_STATES, ps);
        }
        long next = ps.getLongValue(key) + delta;
        ps.put(key, next);
        write(workspaceId, root);
        return next;
    }

    /**
     * 读取 pipeline 数值状态。
     *
     * @param workspaceId 会话隔离键
     * @param key         状态键
     * @return 状态值；不存在或 workspaceId 为 null 时返回 {@code 0}
     */
    public synchronized long getPipelineStateLong(String workspaceId, String key) {
        JSONObject root = read(workspaceId);
        JSONObject ps = root.getJSONObject(PIPELINE_STATES);
        return ps != null ? ps.getLongValue(key) : 0L;
    }

    /**
     * 冷启动时间戳：首次读取时初始化并落盘；此后恒定，防止历史消息全量灌入。
     *
     * @param workspaceId 会话隔离键
     * @return 冷启动时间戳（毫秒）；首次调用时初始化并持久化
     */
    public synchronized long pluginStartTimestamp(String workspaceId) {
        JSONObject root = read(workspaceId);
        JSONObject ps = root.getJSONObject(PIPELINE_STATES);
        long ts = ps != null ? ps.getLongValue(KEY_PLUGIN_START_TIMESTAMP) : 0L;
        if (ts == 0L) {
            ts = System.currentTimeMillis();
            if (ps == null) {
                ps = new JSONObject();
                root.put(PIPELINE_STATES, ps);
            }
            ps.put(KEY_PLUGIN_START_TIMESTAMP, ts);
            write(workspaceId, root);
        }
        return ts;
    }

    // ─────────────────────────── 内部工具 ───────────────────────────

    private JSONObject read(String workspaceId) {
        String content = workspaceStorage.readFile(workspaceId, CHECKPOINT_REL_PATH);
        if (content == null || content.isBlank()) {
            return new JSONObject();
        }
        try {
            Object parsed = JSON.parse(content);
            return parsed instanceof JSONObject o ? o : new JSONObject();
        } catch (Exception e) {
            log.warn("[MemoryCore][Checkpoint] 解析失败，按空重置 workspaceId={}: {}", workspaceId, e.getMessage());
            return new JSONObject();
        }
    }

    private void write(String workspaceId, JSONObject root) {
        String pathStr = workspaceStorage.getWorkspacePath(workspaceId, CHECKPOINT_REL_PATH);
        if (pathStr == null) {
            log.warn("[MemoryCore][Checkpoint] 存储实现不支持本地路径，跳过原子写 workspaceId={}", workspaceId);
            return;
        }
        try {
            Path path = java.nio.file.Paths.get(pathStr);
            Files.createDirectories(path.getParent());
            Path tmp = path.resolveSibling(path.getFileName() + ".tmp");
            Files.writeString(tmp, JSON.toJSONString(root, true), StandardCharsets.UTF_8);
            try {
                Files.move(tmp, path, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (Exception atomicUnsupported) {
                Files.move(tmp, path, StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (Exception e) {
            log.warn("[MemoryCore][Checkpoint] 原子写失败 workspaceId={}: {}", workspaceId, e.getMessage());
        }
    }

    /** 单个 session 的 runner 状态：L0 消息游标 + L1 提取游标 + 最后情境名。 */
    public record RunnerState(long l0MessageCursor, long l1ExtractionCursor, String lastSceneName) {
    }
}
