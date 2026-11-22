package com.jd.genie.agent.memory.core.store;

import com.alibaba.fastjson.JSON;
import com.alibaba.fastjson.JSONArray;
import com.alibaba.fastjson.JSONObject;
import com.jd.genie.agent.memory.core.store.model.MemoryL0Conversation;
import com.jd.genie.agent.memory.core.store.model.MemoryRecordEntry;
import com.jd.genie.agent.memory.core.store.retrieve.MemoryVectorStore;
import com.jd.genie.agent.storage.StorageTemplate;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.locks.ReentrantLock;

/**
 * 数据本体文件存储层（TDD §6，P3 核心新增）。
 *
 * <p>线上模式（{@code provider=vikingdb}）下，SQLite 的简单查库与 L1 数据本体迁至文件：
 * <ul>
 *   <li>L0 原始对话：{@code .memory/memory-core/conversations/YYYY-MM-DD.jsonl}（按天分片，一行一消息）；</li>
 *   <li>L1 记忆记录：{@code .memory/memory-core/records/YYYY-MM-DD.jsonl}（按天分片，一行一记忆）。</li>
 * </ul>
 *
 * <p>本类只承载「数据本体」的增删改查与简单查库（count / listByType / listL0After /
 * listRecentL0 / findL0BySourceIds / countL0BySessionAndRole），检索（向量/关键词召回）
 * 走 {@link MemoryVectorStore}。写 JSONL 用 {@link StorageTemplate#getWorkspacePath}
 * 解析本地可写路径（local 与 sandbox 均返回真实磁盘路径）。
 *
 * <p>并发：per-workspace 写锁（{@link ReentrantLock}）保证同 workspace 的 append 原子性；
 * 读不做锁（JSONL 追加写 + 读最新快照可接受）。
 *
 * @author axuan
 * @since 1.0.0
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class MemoryFileStore {

    /** conversations 目录（L0 原始对话，按天分片）。 */
    public static final String CONVERSATIONS_DIR = ".memory/memory-core/conversations";
    /** records 目录（L1 记忆记录，按天分片）。 */
    public static final String RECORDS_DIR = ".memory/memory-core/records";

    private static final DateTimeFormatter DATE_FMT = DateTimeFormatter.ISO_LOCAL_DATE;

    private final StorageTemplate workspaceStorage;

    /** per-workspace 写锁，保证同 workspace 的 JSONL append 原子性。 */
    private final Map<String, ReentrantLock> writeLocks = new ConcurrentHashMap<>();

    // ─────────────────────────── L0 对话写 ───────────────────────────

    /**
     * 追加一条 L0 对话消息到当天 {@code conversations/*.jsonl}。
     *
     * @param workspaceId 会话隔离键，不能为 null
     * @param l0          L0 对话记录
     * @return 成功写入返回 {@code true}；存储不可用或 IO 失败返回 {@code false}
     */
    public boolean appendL0(String workspaceId, MemoryL0Conversation l0) {
        if (workspaceId == null || l0 == null) {
            return false;
        }
        String path = getWorkspacePath(workspaceId, CONVERSATIONS_DIR + "/" + today(DATE_FMT) + ".jsonl");
        if (path == null) {
            log.warn("[MemoryFile] 存储实现不支持本地路径，跳过 L0 落盘 workspaceId={}", workspaceId);
            return false;
        }
        JSONObject row = new JSONObject();
        row.put("recordId", l0.recordId());
        row.put("sessionKey", l0.sessionKey());
        row.put("role", l0.role());
        row.put("text", l0.messageText());
        row.put("conversationId", l0.conversationId());
        row.put("recordedAt", l0.recordedAt());
        return appendLine(workspaceId, path, row.toJSONString());
    }

    // ─────────────────────────── L1 记录写 ───────────────────────────

    /**
     * 追加一条 L1 记忆到当天 {@code records/*.jsonl}。
     *
     * @param workspaceId 会话隔离键，不能为 null
     * @param record      L1 记忆记录
     * @return 成功写入返回 {@code true}；存储不可用或 IO 失败返回 {@code false}
     */
    public boolean appendL1(String workspaceId, MemoryRecordEntry record) {
        if (workspaceId == null || record == null) {
            return false;
        }
        String path = getWorkspacePath(workspaceId, RECORDS_DIR + "/" + today(DATE_FMT) + ".jsonl");
        if (path == null) {
            log.warn("[MemoryFile] 存储实现不支持本地路径，跳过 L1 落盘 workspaceId={}", workspaceId);
            return false;
        }
        JSONObject row = new JSONObject();
        row.put("recordId", record.recordId());
        row.put("content", record.content());
        row.put("type", record.type());
        row.put("priority", record.priority());
        row.put("sceneName", record.sceneName());
        row.put("conversationId", record.conversationId());
        row.put("sourceMessageIds", record.sourceMessageIds());
        row.put("timestamps", record.timestamps());
        row.put("createdAt", record.createdAt());
        row.put("updatedAt", record.updatedAt());
        return appendLine(workspaceId, path, row.toJSONString());
    }

    // ─────────────────────────── L0 简单查库 ───────────────────────────

    /**
     * 全量读取某 workspace 的 L0 对话（跨天分片，按 recordedAt 升序）。
     *
     * @param workspaceId 会话隔离键
     * @return L0 对话列表；无数据返回空列表
     */
    public List<MemoryL0Conversation> listL0(String workspaceId) {
        List<MemoryL0Conversation> result = new ArrayList<>();
        List<String> files = resolveJsonlFiles(workspaceId, CONVERSATIONS_DIR);
        for (String path : files) {
            for (String line : readLines(path)) {
                MemoryL0Conversation c = parseL0(line);
                if (c != null) {
                    result.add(c);
                }
            }
        }
        result.sort(Comparator.comparingLong(MemoryL0Conversation::recordedAt));
        return result;
    }

    /**
     * 按会话 + 角色统计 L0 消息数（轮次序号用）。
     *
     * @param workspaceId 会话隔离键
     * @param sessionKey  会话标识
     * @param role        消息角色
     * @return 统计数
     */
    public int countL0BySessionAndRole(String workspaceId, String sessionKey, String role) {
        if (sessionKey == null || role == null) {
            return 0;
        }
        int count = 0;
        for (MemoryL0Conversation c : listL0(workspaceId)) {
            if (sessionKey.equals(c.sessionKey()) && role.equals(c.role())) {
                count++;
            }
        }
        return count;
    }

    /**
     * 按时间游标增量读 L0（断点续跑用）。
     *
     * @param workspaceId 会话隔离键
     * @param cursor      游标（recordedAt 毫秒），只返回 {@code recordedAt > cursor} 的记录
     * @param limit       上限
     * @return 按 recordedAt 升序的 L0 列表
     */
    public List<MemoryL0Conversation> listL0After(String workspaceId, long cursor, int limit) {
        List<MemoryL0Conversation> result = new ArrayList<>();
        for (MemoryL0Conversation c : listL0(workspaceId)) {
            if (c.recordedAt() > cursor) {
                result.add(c);
                if (limit > 0 && result.size() >= limit) {
                    break;
                }
            }
        }
        return result;
    }

    /**
     * 最近 N 条 L0（断点记忆用，按 recordedAt 倒序）。
     *
     * @param workspaceId 会话隔离键
     * @param limit       上限
     * @return 最近 N 条 L0（倒序）
     */
    public List<MemoryL0Conversation> listRecentL0(String workspaceId, int limit) {
        List<MemoryL0Conversation> all = listL0(workspaceId);
        if (limit <= 0 || limit >= all.size()) {
            return all;
        }
        return new ArrayList<>(all.subList(all.size() - limit, all.size()));
    }

    /**
     * L0 总数。
     *
     * @param workspaceId 会话隔离键
     * @return L0 消息数
     */
    public int countL0(String workspaceId) {
        return listL0(workspaceId).size();
    }

    // ─────────────────────────── L1 简单查库 ───────────────────────────

    /**
     * 全量读取某 workspace 的 L1 记忆（跨天分片，按 updatedAt 升序）。
     *
     * @param workspaceId 会话隔离键
     * @return L1 记忆列表；无数据返回空列表
     */
    public List<MemoryRecordEntry> listL1(String workspaceId) {
        List<MemoryRecordEntry> result = new ArrayList<>();
        List<String> files = resolveJsonlFiles(workspaceId, RECORDS_DIR);
        for (String path : files) {
            for (String line : readLines(path)) {
                MemoryRecordEntry r = parseL1(line);
                if (r != null) {
                    result.add(r);
                }
            }
        }
        result.sort(Comparator.comparingLong(MemoryRecordEntry::updatedAt));
        return result;
    }

    /**
     * 按类型过滤 L1 记忆（persona / episodic / instruction）。
     *
     * @param workspaceId 会话隔离键
     * @param type        记忆类型
     * @param limit       上限
     * @return 命中记忆（按 updatedAt 倒序）
     */
    public List<MemoryRecordEntry> listByType(String workspaceId, String type, int limit) {
        List<MemoryRecordEntry> result = new ArrayList<>();
        for (MemoryRecordEntry r : listL1(workspaceId)) {
            if (type == null || type.equals(r.type())) {
                result.add(r);
                if (limit > 0 && result.size() >= limit) {
                    break;
                }
            }
        }
        return result;
    }

    /**
     * L1 总数。
     *
     * @param workspaceId 会话隔离键
     * @return L1 记忆数
     */
    public int countL1(String workspaceId) {
        return listL1(workspaceId).size();
    }

    /**
     * 按 record_id 反查 L1 记忆（来源下钻 / 合并用）。
     *
     * @param workspaceId 会话隔离键
     * @param recordId    记忆 record_id
     * @return 命中的记忆；不存在返回 {@code null}
     */
    public MemoryRecordEntry findL1ById(String workspaceId, String recordId) {
        if (recordId == null) {
            return null;
        }
        for (MemoryRecordEntry r : listL1(workspaceId)) {
            if (recordId.equals(r.recordId())) {
                return r;
            }
        }
        return null;
    }

    // ─────────────────────────── L1 记录重写（update/delete/merge） ───────────────────────────

    /**
     * 重写 L1 记忆（update/merge 后落盘）：从所有分片中移除原 record_id 记录，
     * 再追加新版。删除时不追加（仅移除）。
     *
     * @param workspaceId 会话隔离键
     * @param recordId    待重写的 record_id
     * @param replacement 新记录；为 {@code null} 表示删除该记录
     * @return 是否成功
     */
    public boolean rewriteL1(String workspaceId, String recordId,
                             MemoryRecordEntry replacement) {
        if (workspaceId == null || recordId == null) {
            return false;
        }
        ReentrantLock lock = writeLocks.computeIfAbsent(workspaceId, k -> new ReentrantLock());
        lock.lock();
        try {
            List<String> files = resolveJsonlFiles(workspaceId, RECORDS_DIR);
            boolean removed = false;
            for (String path : files) {
                List<String> kept = new ArrayList<>();
                for (String line : readLines(path)) {
                    MemoryRecordEntry r = parseL1(line);
                    if (r != null && recordId.equals(r.recordId())) {
                        removed = true;
                        continue;
                    }
                    kept.add(line);
                }
                writeLines(path, kept);
            }
            if (replacement != null) {
                appendL1(workspaceId, replacement);
            }
            return removed;
        } finally {
            lock.unlock();
        }
    }

    // ─────────────────────────── 内部工具 ───────────────────────────

    private boolean appendLine(String workspaceId, String path, String line) {
        ReentrantLock lock = writeLocks.computeIfAbsent(workspaceId, k -> new ReentrantLock());
        lock.lock();
        try {
            java.nio.file.Path p = java.nio.file.Paths.get(path);
            java.nio.file.Files.createDirectories(p.getParent());
            java.nio.file.Files.writeString(p, line + "\n",
                    java.nio.charset.StandardCharsets.UTF_8,
                    java.nio.file.StandardOpenOption.CREATE, java.nio.file.StandardOpenOption.APPEND);
            return true;
        } catch (Exception e) {
            log.warn("[MemoryFile] JSONL append 失败 workspaceId={} path={}: {}",
                    workspaceId, path, e.getMessage());
            return false;
        } finally {
            lock.unlock();
        }
    }

    private void writeLines(String path, List<String> lines) {
        try {
            java.nio.file.Path p = java.nio.file.Paths.get(path);
            java.nio.file.Files.createDirectories(p.getParent());
            java.nio.file.Files.writeString(p, String.join("\n", lines) + (lines.isEmpty() ? "" : "\n"),
                    java.nio.charset.StandardCharsets.UTF_8);
        } catch (Exception e) {
            log.warn("[MemoryFile] JSONL 重写失败 path={}: {}", path, e.getMessage());
        }
    }

    private List<String> readLines(String path) {
        try {
            java.nio.file.Path p = java.nio.file.Paths.get(path);
            if (!java.nio.file.Files.exists(p)) {
                return List.of();
            }
            return java.nio.file.Files.readAllLines(p, java.nio.charset.StandardCharsets.UTF_8);
        } catch (Exception e) {
            log.warn("[MemoryFile] JSONL 读取失败 path={}: {}", path, e.getMessage());
            return List.of();
        }
    }

    private List<String> resolveJsonlFiles(String workspaceId, String dir) {
        String dirPath = getWorkspacePath(workspaceId, dir);
        if (dirPath == null) {
            return List.of();
        }
        try (java.util.stream.Stream<java.nio.file.Path> stream =
                     java.nio.file.Files.list(java.nio.file.Paths.get(dirPath))) {
            return stream.filter(p -> p.getFileName().toString().endsWith(".jsonl"))
                    .map(java.nio.file.Path::toString)
                    .sorted()
                    .toList();
        } catch (Exception e) {
            return List.of();
        }
    }

    private String getWorkspacePath(String workspaceId, String relativePath) {
        try {
            return workspaceStorage.getWorkspacePath(workspaceId, relativePath);
        } catch (Exception e) {
            return null;
        }
    }

    private String today(DateTimeFormatter fmt) {
        return LocalDate.now().format(fmt);
    }

    private MemoryL0Conversation parseL0(String line) {
        if (StringUtils.isBlank(line)) {
            return null;
        }
        try {
            JSONObject o = JSON.parseObject(line);
            if (o == null) {
                return null;
            }
            return new MemoryL0Conversation(
                    o.getString("recordId"),
                    o.getString("sessionKey"),
                    o.getString("role"),
                    o.getString("text"),
                    o.getString("conversationId"),
                    o.getLongValue("recordedAt"));
        } catch (Exception e) {
            return null;
        }
    }

    private MemoryRecordEntry parseL1(String line) {
        if (StringUtils.isBlank(line)) {
            return null;
        }
        try {
            JSONObject o = JSON.parseObject(line);
            if (o == null) {
                return null;
            }
            return new MemoryRecordEntry(
                    o.getString("recordId"),
                    o.getString("content"),
                    o.getString("type"),
                    o.getIntValue("priority"),
                    o.getString("sceneName"),
                    o.getString("conversationId"),
                    parseStringList(o.getJSONArray("sourceMessageIds")),
                    parseStringList(o.getJSONArray("timestamps")),
                    o.getLongValue("createdAt"),
                    o.getLongValue("updatedAt"));
        } catch (Exception e) {
            return null;
        }
    }

    private List<String> parseStringList(JSONArray arr) {
        if (arr == null) {
            return List.of();
        }
        return arr.toJavaList(String.class);
    }
}