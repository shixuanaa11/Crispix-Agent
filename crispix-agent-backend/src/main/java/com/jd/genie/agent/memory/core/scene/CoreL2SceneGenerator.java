package com.jd.genie.agent.memory.core.scene;

import com.alibaba.fastjson.JSON;
import com.alibaba.fastjson.JSONArray;
import com.alibaba.fastjson.JSONObject;
import com.jd.genie.agent.memory.core.llm.CorePrompts;
import com.jd.genie.agent.memory.llm.MemoryLlmClient;
import com.jd.genie.agent.memory.llm.MemoryLlmTask;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.stereotype.Component;

import java.util.Map;

/**
 * core-L2 场景块整合（LLM 生成，对齐 v7 §7.4 / Cookbook PR 4-B）。
 *
 * <p>本版为"LLM 直接输出场景文件内容"模式：
 * 输入现有场景清单 + 新增记忆 → LLM 一次性输出整合后的场景文件 JSON →
 * {@link SceneBlockStore} 落盘（UPDATE &gt; MERGE &gt; CREATE，上限 {@value SceneBlockStore#MAX_SCENES}）。
 *
 * <p>PERSONA_UPDATE_REQUEST 信号解析（发现新画像信息时置 checkpoint 标记，供 L3 触发）：
 * 解析结果经返回值透出，由 pipeline 写入 checkpoint。
 *
 * @author axuan
 * @since 1.0.0
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class CoreL2SceneGenerator {

    private final MemoryLlmClient memoryLlmClient;
    private final SceneBlockStore sceneBlockStore;

    /**
     * 执行一次 L2 场景整合。
     *
     * @param workspaceId 会话隔离键，不能为 null
     * @param newMemories 本轮新增记忆文本（episodic/persona，含 scene_name）；为空白时直接返回 false
     * @return 是否检测到 PERSONA_UPDATE_REQUEST 信号（供 L3 触发）
     */
    public boolean consolidate(String workspaceId, String newMemories) {
        if (StringUtils.isBlank(newMemories)) {
            return false;
        }
        Map<String, String> existingScenes = sceneBlockStore.readAllSceneBodies(workspaceId);
        String userPrompt = CorePrompts.buildL2UserPrompt(existingScenes, newMemories);
        String output = memoryLlmClient.ask(MemoryLlmTask.L2, userPrompt);
        if (StringUtils.isBlank(output)) {
            log.warn("[MemoryCore][L2] LLM 无输出 workspaceId={}", workspaceId);
            return false;
        }
        String cleaned = stripCodeFence(output.trim());
        JSONArray array = null;
        try {
            Object parsed = JSON.parse(cleaned);
            if (parsed instanceof JSONArray a) {
                array = a;
            }
        } catch (Exception e) {
            int start = cleaned.indexOf('[');
            int end = cleaned.lastIndexOf(']');
            if (start >= 0 && end > start) {
                try {
                    Object parsed = JSON.parse(cleaned.substring(start, end + 1));
                    if (parsed instanceof JSONArray a) {
                        array = a;
                    }
                } catch (Exception ignored) {
                    // fall through
                }
            }
        }
        if (array == null) {
            log.warn("[MemoryCore][L2] 无法解析输出: {}", StringUtils.abbreviate(output, 200));
            return false;
        }

        int updated = 0;
        int created = 0;
        int merged = 0;
        boolean personaSignal = false;
        for (int i = 0; i < array.size(); i++) {
            JSONObject obj = array.getJSONObject(i);
            if (obj == null) {
                continue;
            }
            String action = StringUtils.defaultIfBlank(obj.getString("action"), "update").trim().toLowerCase();
            String file = obj.getString("file");
            String content = obj.getString("content");
            if (StringUtils.isBlank(file) || StringUtils.isBlank(content)) {
                continue;
            }
            boolean ok = sceneBlockStore.saveSceneContent(workspaceId, file, content);
            if (!ok) {
                continue;
            }
            switch (action) {
                case "create" -> created++;
                case "merge" -> {
                    merged++;
                    removeMergedScenes(workspaceId, obj.getJSONArray("merged_files"));
                }
                default -> updated++;
            }
        }
        // PERSONA_UPDATE_REQUEST 信号：解析 LLM 文本输出中的标记
        personaSignal = parsePersonaUpdateSignal(output) != null;
        log.info("[MemoryCore][L2] 场景整合完成 workspaceId={} updated={} created={} merged={} "
                        + "personaSignal={} sceneCount={}",
                workspaceId, updated, created, merged, personaSignal, sceneBlockStore.countScenes(workspaceId));
        return personaSignal;
    }

    private void removeMergedScenes(String workspaceId, JSONArray mergedFiles) {
        if (mergedFiles == null) {
            return;
        }
        for (int i = 0; i < mergedFiles.size(); i++) {
            String file = mergedFiles.getString(i);
            if (StringUtils.isNotBlank(file)) {
                sceneBlockStore.removeScene(workspaceId,
                        file.endsWith(".md") ? file.substring(0, file.length() - 3) : file);
            }
        }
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

    /**
     * 解析 PERSONA_UPDATE_REQUEST 信号（对齐 Cookbook PR 4-B 解析逻辑）。
     *
     * @param llmOutput LLM 原始输出；可为 {@code null}
     * @return 信号 reason 文本；未检测到信号或入参为 {@code null} 时返回 {@code null}
     */
    public static String parsePersonaUpdateSignal(String llmOutput) {
        if (llmOutput == null) {
            return null;
        }
        java.util.regex.Matcher m = java.util.regex.Pattern.compile(
                "\\[PERSONA_UPDATE_REQUEST\\]\\s*(?:reason:\\s*)?(.+?)\\s*\\[/PERSONA_UPDATE_REQUEST\\]",
                java.util.regex.Pattern.DOTALL).matcher(llmOutput);
        if (m.find()) {
            return m.group(1).trim();
        }
        java.util.regex.Matcher m2 = java.util.regex.Pattern.compile(
                "PERSONA_UPDATE_REQUEST:\\s*(.+?)(?:\\n|$)").matcher(llmOutput);
        if (m2.find()) {
            return m2.group(1).trim();
        }
        return null;
    }
}
