package com.jd.genie.model.response.tool;

import com.jd.genie.common.ToolImageResult;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serial;
import java.io.Serializable;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

/**
 * 工具历史详情单条记录（来自 tool_history 表，用于工具详情页展示）
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ToolHistoryDetailResponse implements Serializable {
    @Serial
    private static final long serialVersionUID = 1L;

    
    private String userId;

    private String taskId;

    private String toolId;


    /**
     * 状态：pending-处理中, success-成功, failed-失败
     */
    private String status;

    /**
     * 错误消息
     */
    private String errorMessage;

    /**
     * 输入参数（已解析为 Map）
     */
    private Map<String, Object> inputParams;

    /**
     * 输出结果（包含files文件数组）
     */
    private ToolOutputResult outputResult;

    /**
     * 生成时长
     */
    private Integer processingTime;

    /**
     * 创建时间
     */
    private LocalDateTime createdAt;

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class ToolOutputResult implements Serializable {
        @Serial
        private static final long serialVersionUID = 1L;

        /**
         * 返回文件信息
         */
        private List<ToolImageResult> files;

        private Integer fileCount;
    }
}
