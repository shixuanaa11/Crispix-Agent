package com.jd.genie.agent.memory.core.persona;

import com.jd.genie.agent.memory.core.llm.CorePrompts;
import com.jd.genie.agent.memory.core.scene.SceneBlockStore;
import com.jd.genie.agent.memory.llm.MemoryLlmClient;
import com.jd.genie.agent.memory.llm.MemoryLlmTask;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.stereotype.Component;

import java.util.Map;

/**
 * core-L3 用户画像生成（LLM，对齐 v7 §7.5 / Cookbook PR 4-C）。
 *
 * <p>模式：
 * <ul>
 *   <li><b>first</b>：无现有 persona → 发送全部场景块 + 新增 persona 记忆；</li>
 *   <li><b>incremental</b>：有现有 persona → 以现有正文为基线，融合新增记忆。</li>
 * </ul>
 *
 * <p>后处理：剥离 scene-navigation 区 → XML 转义 → 截断 2000 字符 → 重新追加导航。
 *
 * @author axuan
 * @since 1.0.0
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class CoreL3PersonaGenerator {

    private final MemoryLlmClient memoryLlmClient;
    private final PersonaFileStore personaFileStore;
    private final SceneBlockStore sceneBlockStore;

    /**
     * 生成 / 增量更新 persona.md。
     *
     * @param workspaceId        会话隔离键，不能为 null
     * @param newPersonaMemories 新增 persona 记忆文本（含优先级）；增量模式且为空时跳过
     * @return 是否成功生成；无新增素材或 LLM 无输出时返回 {@code false}
     */
    public boolean generate(String workspaceId, String newPersonaMemories) {
        String existing = personaFileStore.read(workspaceId);
        String mode = existing != null ? "incremental" : "first";
        if ("incremental".equals(mode) && StringUtils.isBlank(newPersonaMemories)) {
            // 无新增画像信息，跳过（避免重复生成）
            return false;
        }
        Map<String, String> sceneBodies = sceneBlockStore.readAllSceneBodies(workspaceId);
        if (sceneBodies.isEmpty() && StringUtils.isBlank(newPersonaMemories)) {
            log.debug("[MemoryCore][L3] 无场景块且无新增记忆，跳过 persona 生成 workspaceId={}", workspaceId);
            return false;
        }
        String userPrompt = CorePrompts.buildL3UserPrompt(existing, sceneBodies, newPersonaMemories);
        String output = memoryLlmClient.ask(MemoryLlmTask.L3, userPrompt);
        if (StringUtils.isBlank(output)) {
            log.warn("[MemoryCore][L3] LLM 无输出 workspaceId={} mode={}", workspaceId, mode);
            return false;
        }
        String persona = output.trim();
        persona = stripCodeFence(persona);
        // 后处理：剥离导航区（LLM 可能复写导航）→ XML 转义 → 截断 → 追加导航
        persona = PersonaFileStore.stripSceneNavigation(persona);
        persona = escapeXmlTags(persona);
        personaFileStore.write(workspaceId, persona);
        String navigation = sceneBlockStore.buildNavigation(workspaceId);
        personaFileStore.appendSceneNavigation(workspaceId, navigation);
        log.info("[MemoryCore][L3] persona 生成完成 workspaceId={} mode={} chars={}",
                workspaceId, mode, persona.length());
        return true;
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
     * XML 转义（对齐 Cookbook PR 4-C 后处理）：避免 persona 内容破坏注入 XML 结构。
     *
     * @param text 待转义文本；可为 {@code null}
     * @return 转义后的文本；入参为 {@code null} 时返回 {@code null}
     */
    public static String escapeXmlTags(String text) {
        if (text == null) {
            return null;
        }
        return text.replace("&", "&amp;")
                .replace("<", "&lt;")
                .replace(">", "&gt;");
    }
}
