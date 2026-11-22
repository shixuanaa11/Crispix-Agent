package com.jd.genie.agent.memory.write;

import com.jd.genie.agent.dto.File;
import lombok.Builder;

import java.util.Map;

/**
 * 媒体产物捕获参数，由 Agent act 阶段传入 MemoryWriter 记录产物元数据。
 *
 * @author axuan
 * @since 1.0.0
 */
@Builder
public record ArtifactCapture(
        /** 画布节点 ID，关联该产物对应的工具调用节点 */
        String nodeId,
        /** 生成该产物的工具名称 */
        String toolName,
        /** 轮次序号（0-based） */
        int turnIndex,
        /** 产物文件唯一标识 */
        String fileId,
        /** 产物在 COS 上的访问地址 */
        String cosUrl,
        /** 产物原始文件名 */
        String fileName,
        /** 媒体类型：image / video / audio 等 */
        String mediaType,
        /** 生成产物的提示词摘要 */
        String promptShort,
        /** 父产物文件 ID，级联子产物时非 null */
        String parentFileId,
        /** 事件附带的扩展示例数据 */
        Map<String, Object> eventData,
        /** 产物文件对象 */
        File productFile
) {
}
