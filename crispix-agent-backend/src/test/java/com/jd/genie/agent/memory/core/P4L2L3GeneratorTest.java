package com.jd.genie.agent.memory.core;

import com.jd.genie.agent.memory.core.persona.CoreL3PersonaGenerator;
import com.jd.genie.agent.memory.core.persona.PersonaFileStore;
import com.jd.genie.agent.memory.core.scene.CoreL2SceneGenerator;
import com.jd.genie.agent.memory.core.scene.SceneBlockStore;
import com.jd.genie.agent.storage.LocalStorageTemplate;
import com.jd.genie.config.AgentWorkspaceProperties;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * P4-A2 验证：LLM 输出落盘（scene_blocks + persona）、PERSONA_UPDATE_REQUEST 信号解析、XML 转义与导航剥离。
 * （LLM 调用本身依赖真实模型，这里覆盖所有纯 Java 逻辑。）
 */
class P4L2L3GeneratorTest {

    private AgentWorkspaceProperties props;
    private LocalStorageTemplate storage;
    private SceneBlockStore sceneStore;
    private PersonaFileStore personaStore;

    @BeforeEach
    void setUp() throws Exception {
        props = new AgentWorkspaceProperties();
        props.setLocalRoot("target/smoke-ws-l2l3");
        storage = new LocalStorageTemplate(props);
        Path root = Path.of("target/smoke-ws-l2l3");
        if (Files.exists(root)) {
            try (var paths = Files.walk(root)) {
                paths.sorted(java.util.Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
            }
        }
        sceneStore = new SceneBlockStore(storage);
        personaStore = new PersonaFileStore(storage);
    }

    @Test
    void sceneContentPersist_metaParsedAndIndexUpdated() {
        String ws = "scene-ws";
        String llmOutput = """
                -----META-START-----
                created: 2026-07-30T10:00:00Z
                updated: 2026-08-01T10:00:00Z
                summary: 天猫手机壳卖家主图设计协作场景
                heat: 3
                -----META-END-----

                ## User Core Traits
                用户是注重效率的电商卖家。

                ## Core Narrative
                用户在 618 大促前确认了主图方案。
                """;
        boolean ok = sceneStore.saveSceneContent(ws, "手机壳主图设计.md", llmOutput);
        assertTrue(ok);

        // 索引更新
        List<SceneBlockStore.SceneInfo> scenes = sceneStore.listScenes(ws);
        assertEquals(1, scenes.size());
        assertEquals("手机壳主图设计", scenes.get(0).name());
        assertEquals(3, scenes.get(0).heat());
        assertTrue(scenes.get(0).summary().contains("手机壳"));

        // 文件正文落盘（含 META 头）
        String body = storage.readFile(ws, ".memory/memory-core/scene_blocks/手机壳主图设计.md");
        assertNotNull(body);
        assertTrue(body.contains("-----META-START-----"));
        assertTrue(body.contains("## Core Narrative"));

        // 导航生成
        String nav = sceneStore.buildNavigation(ws);
        assertTrue(nav.contains("手机壳主图设计"));
        System.out.println("scene_blocks 落盘 OK: " + nav.replace("\n", " | "));
    }

    @Test
    void sceneLimitProtection_ignoresNewCreateWhenFull() {
        String ws = "scene-full";
        int max = SceneBlockStore.MAX_SCENES;
        // 填满场景
        for (int i = 1; i <= max; i++) {
            String body = "-----META-START-----\nsummary: 场景" + i + "\nheat: 1\n-----META-END-----\n## Core Narrative\n";
            sceneStore.saveSceneContent(ws, "场景" + i + ".md", body);
        }
        assertEquals(max, sceneStore.countScenes(ws));
        // 满后新建应被忽略
        boolean rejected = sceneStore.saveSceneContent(ws, "新场景.md",
                "-----META-START-----\nsummary: 新场景\nheat: 1\n-----META-END-----\n## Core Narrative\n");
        assertFalse(rejected, "已达上限，新建应被忽略");
        assertEquals(max, sceneStore.countScenes(ws));
        // 已存在文件的 update 仍允许
        boolean updated = sceneStore.saveSceneContent(ws, "场景1.md",
                "-----META-START-----\nsummary: 场景1已更新\nheat: 5\n-----META-END-----\n## Core Narrative\n");
        assertTrue(updated);
        assertEquals(5, sceneStore.listScenes(ws).get(0).heat());
        System.out.println("场景上限保护 OK: max=" + max + " count=" + sceneStore.countScenes(ws));
    }

    @Test
    void personaUpdateSignal_parsesBothFormats() {
        String block = "先输出场景整合\n\n[PERSONA_UPDATE_REQUEST]\nreason: 发现用户新偏好：倾向于使用暗色主题做 UI 设计\n[/PERSONA_UPDATE_REQUEST]\n";
        String inline = "PERSONA_UPDATE_REQUEST: 用户要求以后都用简体中文\n后续内容";
        assertTrue(CoreL2SceneGenerator.parsePersonaUpdateSignal(block).contains("暗色主题"));
        assertTrue(CoreL2SceneGenerator.parsePersonaUpdateSignal(inline).contains("简体中文"));
        assertNull(CoreL2SceneGenerator.parsePersonaUpdateSignal("无信号输出"));
        System.out.println("PERSONA_UPDATE_REQUEST 解析 OK");
    }

    @Test
    void personaEscapeAndNavigationRoundTrip() {
        String ws = "persona-ws";
        // XML 转义
        assertEquals("用户喜欢 3 &lt;5 小时 &amp; 专注",
                CoreL3PersonaGenerator.escapeXmlTags("用户喜欢 3 <5 小时 & 专注"));
        // 写 + 追加导航 + 剥离导航读取
        personaStore.write(ws, "# User Narrative Profile\n> **Archetype**: 电商卖家");
        personaStore.appendSceneNavigation(ws, "## 可用场景\n- 手机壳设计: xxx\n");
        String read = personaStore.read(ws);
        assertNotNull(read);
        assertFalse(read.contains("可用场景"), "read 应剔除导航区");
        assertTrue(read.contains("Archetype"));
        // stripSceneNavigation 静态方法
        String stripped = PersonaFileStore.stripSceneNavigation("正文\n\n## 可用场景\n- xxx");
        assertEquals("正文", stripped);
        System.out.println("persona 后处理 OK");
    }

    @Test
    void sceneBodiesReadable() {
        String ws = "bodies-ws";
        sceneStore.saveSceneContent(ws, "a.md",
                "-----META-START-----\nsummary: A\nheat: 1\n-----META-END-----\n## Core Narrative\nAAA");
        sceneStore.saveSceneContent(ws, "b.md",
                "-----META-START-----\nsummary: B\nheat: 2\n-----META-END-----\n## Core Narrative\nBBB");
        Map<String, String> bodies = sceneStore.readAllSceneBodies(ws);
        assertEquals(2, bodies.size());
        assertTrue(bodies.get("a.md").contains("AAA"));
        System.out.println("readAllSceneBodies OK: " + bodies.keySet());
    }
}
