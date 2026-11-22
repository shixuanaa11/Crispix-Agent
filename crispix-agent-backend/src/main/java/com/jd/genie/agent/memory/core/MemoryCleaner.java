package com.jd.genie.agent.memory.core;

import com.jd.genie.agent.memory.core.store.MemoryFileStore;
import com.jd.genie.agent.memory.core.store.retrieve.MemoryVectorStore;
import com.jd.genie.agent.storage.StorageTemplate;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.Collection;

/**
 * 记忆资源回收执行器（refine §7.8 · P6，P3 改走抽象）。
 *
 * <p>负责执行实际的回收动作：
 * <ul>
 *   <li>调用 {@link MemoryVectorStore#closeWorkspace(String)}：本地模式关闭空闲 workspace 的
 *       SQLite 连接（连接池 GC），线上模式关闭向量库句柄（本版留空钩子）；</li>
 *   <li>清理该 workspace 的{@link MemoryFileStore}数据本体文件（conversations / records JSONL），
 *       释放磁盘空间。</li>
 * </ul>
 *
 * <p>解决 P5 遗留的 SQLite 连接无调用点、连接只增不减问题。
 *
 * @author axuan
 * @since 1.0.0
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class MemoryCleaner {

    private final MemoryVectorStore memoryVectorStore;
    private final MemoryFileStore fileStore;
    private final StorageTemplate workspaceStorage;

    /**
     * 关闭给定 workspace 集合的计算资源（幂等，缺失的 workspace 自动忽略）。
     *
     * @param workspaceIds 待回收的 workspaceId 集合，可为 null（为 null 或空时直接返回）
     * @return 本次实际回收的 workspace 数
     */
    public int closeWorkspaces(Collection<String> workspaceIds) {
        if (workspaceIds == null || workspaceIds.isEmpty()) {
            return 0;
        }
        int closed = 0;
        for (String workspaceId : workspaceIds) {
            if (workspaceId == null) {
                continue;
            }
            memoryVectorStore.closeWorkspace(workspaceId);
            deleteDataFiles(workspaceId);
            closed++;
        }
        log.info("[MemoryCleaner] 资源回收完成，共回收 {} 个 workspace", closed);
        return closed;
    }

    /** 删除 workspace 的 L0/L1 数据本体文件（conversations / records 目录）。 */
    private void deleteDataFiles(String workspaceId) {
        deleteDir(workspaceId, MemoryFileStore.CONVERSATIONS_DIR);
        deleteDir(workspaceId, MemoryFileStore.RECORDS_DIR);
    }

    private void deleteDir(String workspaceId, String relativeDir) {
        try {
            String dirPath = workspaceStorage.getWorkspacePath(workspaceId, relativeDir);
            if (dirPath == null) {
                return;
            }
            java.nio.file.Path dir = java.nio.file.Paths.get(dirPath);
            if (!java.nio.file.Files.exists(dir)) {
                return;
            }
            try (java.util.stream.Stream<java.nio.file.Path> stream = java.nio.file.Files.walk(dir)) {
                stream.sorted(java.util.Comparator.reverseOrder())
                        .forEach(p -> {
                            try {
                                java.nio.file.Files.deleteIfExists(p);
                            } catch (Exception ignored) {
                                // 单个文件删除失败不阻断
                            }
                        });
            }
        } catch (Exception e) {
            log.warn("[MemoryCleaner] 删除数据文件失败 workspaceId={} dir={}: {}",
                    workspaceId, relativeDir, e.getMessage());
        }
    }
}