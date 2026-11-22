package com.jd.genie.agent.memory.core.scene;

import com.alibaba.fastjson.JSON;
import com.alibaba.fastjson.JSONArray;
import com.alibaba.fastjson.JSONObject;
import com.jd.genie.agent.storage.StorageTemplate;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * core-L2 场景块存储（对齐 v7 §7.4）。
 *
 * <p>产出：
 * <ul>
 *   <li>{@code scene_blocks/{场景名}.md}（带 META 头 created/updated/summary/heat）；</li>
 *   <li>{@code .metadata/scene_index.json}（场景索引）。</li>
 * </ul>
 *
 * <p>策略优先级 UPDATE &gt; MERGE &gt; CREATE；场景上限 {@value #MAX_SCENES}。
 *
 * @author axuan
 * @since 1.0.0
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class SceneBlockStore {

    public static final int MAX_SCENES = 15;

    private static final String SCENE_BLOCKS_DIR = ".memory/memory-core/scene_blocks";
    private static final String SCENE_INDEX_PATH = ".memory/memory-core/.metadata/scene_index.json";

    private final StorageTemplate workspaceStorage;

    /**
     * 保存一个场景块：UPDATE（已存在）或 CREATE（新场景）。
     *
     * @param workspaceId 会话隔离键
     * @param sceneName   场景名；经 {@link #sanitizeName} 清洗，非法时返回 {@code null}
     * @param summary     场景摘要
     * @param heat        场景热度（整数）
     * @return 场景文件名（{@code xxx.md}）；名字非法时返回 {@code null}
     */
    public synchronized String saveScene(String workspaceId, String sceneName, String summary, int heat) {
        String safeName = sanitizeName(sceneName);
        if (safeName == null) {
            log.warn("[MemoryCore][Scene] 非法场景名: {}", sceneName);
            return null;
        }
        String fileName = safeName + ".md";
        String filePath = SCENE_BLOCKS_DIR + "/" + fileName;

        String existing = workspaceStorage.readFile(workspaceId, filePath);
        long now = System.currentTimeMillis();
        String created = existing != null ? extractMeta(existing, "created") : isoNow(now);
        String body = buildSceneDoc(created, isoNow(now), summary, heat);
        workspaceStorage.writeFile(workspaceId, filePath, body);
        updateIndex(workspaceId, safeName, summary, heat);
        log.info("[MemoryCore][Scene] 保存场景 workspaceId={} file={} mode={}",
                workspaceId, fileName, existing != null ? "update" : "create");
        return fileName;
    }

    /**
     * 落盘 LLM 生成的场景文件正文（对齐 Cookbook PR 4-B：完整 META 头 + 章节）。
     *
     * <p>文件正文需自带 {@code -----META-START-----} 头；summary/heat 从 META 头解析并同步索引。
     * 已达场景上限（≥{@link #MAX_SCENES}）时，新文件名一律忽略（仅允许 UPDATE 已存在文件）。
     *
     * @param workspaceId 会话隔离键
     * @param fileName    场景文件名（{@code xxx.md}）
     * @param body        LLM 生成的完整文件正文
     * @return 是否落盘成功（忽略返回 false）
     */
    public synchronized boolean saveSceneContent(String workspaceId, String fileName, String body) {
        String safeName = sanitizeName(fileName.endsWith(".md") ? fileName.substring(0, fileName.length() - 3) : fileName);
        if (safeName == null || body == null || body.isBlank()) {
            log.warn("[MemoryCore][Scene] LLM 场景输出非法 fileName={}", fileName);
            return false;
        }
        String filePath = SCENE_BLOCKS_DIR + "/" + safeName + ".md";
        boolean exists = workspaceStorage.readFile(workspaceId, filePath) != null;
        if (!exists && countScenes(workspaceId) >= MAX_SCENES) {
            log.warn("[MemoryCore][Scene] 场景已达上限 {}，忽略新建: {}", MAX_SCENES, safeName);
            return false;
        }
        String summary = extractMeta(body, "summary");
        String heatStr = extractMeta(body, "heat");
        int heat = 0;
        if (heatStr != null) {
            try {
                heat = Integer.parseInt(heatStr.trim());
            } catch (NumberFormatException ignored) {
                // 非数字保持 0
            }
        }
        workspaceStorage.writeFile(workspaceId, filePath, body.trim() + "\n");
        if (exists) {
            // 保留原始 created
            String original = workspaceStorage.readFile(workspaceId, filePath);
            String created = extractMeta(original, "created");
            if (created != null) {
                workspaceStorage.writeFile(workspaceId, filePath,
                        body.trim().replaceFirst("(?m)^created:.*$", "created: " + created) + "\n");
            }
        }
        updateIndex(workspaceId, safeName,
                summary != null ? summary : safeName, heat);
        log.info("[MemoryCore][Scene] LLM 场景落盘 workspaceId={} file={} mode={}",
                workspaceId, fileName, exists ? "update" : "create");
        return true;
    }

    /**
     * 删除一个场景块（MERGE 后清理），并从索引移除。
     *
     * @param workspaceId 会话隔离键
     * @param sceneName   场景名；名字非法时直接返回
     */
    public synchronized void removeScene(String workspaceId, String sceneName) {
        String safeName = sanitizeName(sceneName);
        if (safeName == null) {
            return;
        }
        workspaceStorage.writeFile(workspaceId, SCENE_BLOCKS_DIR + "/" + safeName + ".md", "[DELETED]");
        removeFromIndex(workspaceId, safeName);
        log.info("[MemoryCore][Scene] 删除场景 workspaceId={} name={}", workspaceId, safeName);
    }

    /**
     * 场景总数（≥15 红色预警，L2 需先 MERGE）。
     *
     * @param workspaceId 会话隔离键
     * @return 场景数量；索引为空时返回 0
     */
    public synchronized int countScenes(String workspaceId) {
        JSONArray index = readIndex(workspaceId);
        return index != null ? index.size() : 0;
    }

    /**
     * 读取场景索引。
     *
     * @param workspaceId 会话隔离键
     * @return 场景列表（按 heat 降序）；索引为空时返回空列表
     */
    public synchronized List<SceneInfo> listScenes(String workspaceId) {
        List<SceneInfo> result = new ArrayList<>();
        JSONArray index = readIndex(workspaceId);
        if (index == null) {
            return result;
        }
        for (int i = 0; i < index.size(); i++) {
            JSONObject o = index.getJSONObject(i);
            if (o == null) {
                continue;
            }
            result.add(new SceneInfo(
                    o.getString("name"),
                    o.getString("summary"),
                    o.getIntValue("heat")));
        }
        result.sort(Comparator.comparingInt(SceneInfo::heat).reversed());
        return result;
    }

    /**
     * 生成 {@code <scene-navigation>} 块正文。
     *
     * @param workspaceId 会话隔离键
     * @return 导航正文；无场景时返回空串
     */
    public synchronized String buildNavigation(String workspaceId) {
        List<SceneInfo> scenes = listScenes(workspaceId);
        if (scenes.isEmpty()) {
            return "";
        }
        java.util.Map<String, String> bodies = readAllSceneBodies(workspaceId);
        StringBuilder sb = new StringBuilder();
        sb.append("## 可用场景\n");
        for (SceneInfo scene : scenes) {
            String path = SCENE_BLOCKS_DIR + "/" + sanitizeName(scene.name()) + ".md";
            String body = bodies.get(sanitizeName(scene.name()) + ".md");
            boolean hasFlow = body != null && body.contains("```mermaid");
            sb.append("- ").append(scene.name()).append(": ")
                    .append(scene.summary() != null ? scene.summary() : "")
                    .append(hasFlow ? "（含任务流程图）" : "")
                    .append("\n  路径: ").append(path).append("\n");
        }
        return sb.toString().trim();
    }

    /**
     * 读取全部场景块正文（L2/L3 LLM 生成的输入素材）。
     *
     * @return {@code fileName -> body}；无场景返回空 Map
     */
    public synchronized java.util.Map<String, String> readAllSceneBodies(String workspaceId) {
        java.util.Map<String, String> result = new java.util.LinkedHashMap<>();
        for (SceneInfo scene : listScenes(workspaceId)) {
            String fileName = sanitizeName(scene.name()) + ".md";
            String body = workspaceStorage.readFile(workspaceId, SCENE_BLOCKS_DIR + "/" + fileName);
            if (body != null && !body.isBlank()) {
                result.put(fileName, body);
            }
        }
        return result;
    }

    // ─────────────────────────── 内部工具 ───────────────────────────

    private String buildSceneDoc(String created, String updated, String summary, int heat) {
        return "-----META-START-----\n"
                + "created: " + created + "\n"
                + "updated: " + updated + "\n"
                + "summary: " + (summary != null ? summary : "") + "\n"
                + "heat: " + heat + "\n"
                + "-----META-END-----\n\n"
                + "## Core Narrative\n"
                + (summary != null ? summary : "") + "\n";
    }

    private String extractMeta(String doc, String key) {
        for (String line : doc.split("\n")) {
            if (line.startsWith(key + ":")) {
                return line.substring(key.length() + 1).trim();
            }
        }
        return null;
    }

    private void updateIndex(String workspaceId, String name, String summary, int heat) {
        JSONArray index = readIndex(workspaceId);
        boolean found = false;
        for (int i = 0; i < index.size(); i++) {
            JSONObject o = index.getJSONObject(i);
            if (o != null && name.equals(o.getString("name"))) {
                o.put("summary", summary);
                o.put("heat", heat);
                found = true;
                break;
            }
        }
        if (!found) {
            JSONObject o = new JSONObject();
            o.put("name", name);
            o.put("summary", summary);
            o.put("heat", heat);
            index.add(o);
        }
        writeIndex(workspaceId, index);
    }

    private void removeFromIndex(String workspaceId, String name) {
        JSONArray index = readIndex(workspaceId);
        index.removeIf(o -> o instanceof JSONObject jo && name.equals(jo.getString("name")));
        writeIndex(workspaceId, index);
    }

    private JSONArray readIndex(String workspaceId) {
        String content = workspaceStorage.readFile(workspaceId, SCENE_INDEX_PATH);
        if (content == null || content.isBlank()) {
            return new JSONArray();
        }
        try {
            Object parsed = JSON.parse(content);
            return parsed instanceof JSONArray a ? a : new JSONArray();
        } catch (Exception e) {
            log.warn("[MemoryCore][Scene] scene_index 解析失败: {}", e.getMessage());
            return new JSONArray();
        }
    }

    private void writeIndex(String workspaceId, JSONArray index) {
        // writeFile 内部自动创建父目录，无需本地 mkdirs（sandbox 下 resolve 返回 null）
        workspaceStorage.writeFile(workspaceId, SCENE_INDEX_PATH, JSON.toJSONString(index, true));
    }

    private String sanitizeName(String name) {
        if (name == null || name.trim().isEmpty()) {
            return null;
        }
        String cleaned = name.trim()
                .replaceAll("[\\s()/:，。？！、\\\\/<>]", "-")
                .replaceAll("-+", "-")
                .replaceAll("^-|-$", "");
        return cleaned.isEmpty() ? null : cleaned;
    }

    private String isoNow(long now) {
        return java.time.Instant.ofEpochMilli(now).toString();
    }

    /** 场景索引信息。 */
    public record SceneInfo(String name, String summary, int heat) {
    }
}
