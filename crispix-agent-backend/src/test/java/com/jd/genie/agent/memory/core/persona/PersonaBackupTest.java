package com.jd.genie.agent.memory.core.persona;

import com.jd.genie.agent.storage.LocalStorageTemplate;
import com.jd.genie.config.AgentWorkspaceProperties;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;

/**
 * P5.5 验证（A4）：persona.md 重写前备份到 {@code .backup/}，最多保留 3 份。
 */
class PersonaBackupTest {

    private AgentWorkspaceProperties props;
    private LocalStorageTemplate storage;
    private PersonaFileStore personaStore;

    @BeforeEach
    void setUp() throws Exception {
        props = new AgentWorkspaceProperties();
        props.setLocalRoot("target/smoke-ws-persona-bak");
        storage = new LocalStorageTemplate(props);
        Path root = Path.of("target/smoke-ws-persona-bak");
        if (Files.exists(root)) {
            try (var paths = Files.walk(root)) {
                paths.sorted(java.util.Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
            }
        }
        personaStore = new PersonaFileStore(storage);
    }

    private List<String> listBackups(String workspaceId) {
        Path dir = storage.resolve(workspaceId, ".memory/memory-core/.backup");
        if (!Files.isDirectory(dir)) {
            return List.of();
        }
        try (Stream<Path> stream = Files.list(dir)) {
            return stream.map(p -> p.getFileName().toString())
                    .sorted()
                    .collect(Collectors.toList());
        } catch (Exception e) {
            return List.of();
        }
    }

    @Test
    void write_createsRotatingBackups() {
        String ws = "bak-ws";
        // 首次写入：无备份（无旧文件可备）
        personaStore.write(ws, "画像 v1");
        assertEquals(List.of(), listBackups(ws), "首次写入不应产生备份");

        // 第二次写入：备份 v1
        personaStore.write(ws, "画像 v2");
        List<String> backups1 = listBackups(ws);
        assertEquals(1, backups1.size(), "第二次写入应备份 v1");

        // 第三次写入：备份 v2，保留 v1+v2
        personaStore.write(ws, "画像 v3");
        List<String> backups2 = listBackups(ws);
        assertEquals(2, backups2.size(), "第三次写入应备份 v1,v2");

        // 第四次写入：备份 v3，删除最旧 v1，保留 v2,v3（≤3 份）
        personaStore.write(ws, "画像 v4");
        List<String> backups3 = listBackups(ws);
        assertEquals(3, backups3.size(), "最多保留 3 份备份");
        assertTrue(backups3.stream().allMatch(n -> n.startsWith("persona-")), "备份均以 persona- 开头");

        // 第五次写入：仍为 3 份（轮转删除最旧）
        personaStore.write(ws, "画像 v5");
        List<String> backups4 = listBackups(ws);
        assertEquals(3, backups4.size(), "超出上限后保持 3 份");
        // 最新内容正确
        assertEquals("画像 v5", personaStore.read(ws));

        System.out.println("persona 备份轮转 OK: " + backups4);
    }

    @Test
    void read_stripsSceneNavigation() {
        String ws = "strip-ws";
        personaStore.write(ws, "# 用户画像\n偏好暖色\n\n## 可用场景\n- 场景A");
        String read = personaStore.read(ws);
        assertNotNull(read);
        assertFalse(read.contains("可用场景"), "read 应剔除 scene-navigation");
        assertTrue(read.contains("偏好暖色"));
        System.out.println("persona read 剥离导航 OK");
    }
}
