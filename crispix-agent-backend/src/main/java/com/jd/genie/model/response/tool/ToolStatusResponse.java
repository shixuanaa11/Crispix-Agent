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
 * 工具状态响应
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ToolStatusResponse implements Serializable {
    
    @Serial
    private static final long serialVersionUID = 1L;
    
    /**
     * 任务ID
     */
    private String taskId;
    
    /**
     * 工具ID
     */
    private String toolId;
    
    /**
     * 工具名称
     */
    private String toolName;
    
    /**
     * 状态：pending-处理中，success-成功，failed-失败
     */
    private String status;
    
    /**
     * 错误信息（如果失败）
     */
    private String errorMessage;
    
    /**
     * 输入参数（包含fileId数组）
     */
    private Map<String, Object> inputParams;
    
    /**
     * 输出结果（包含files文件数组）
     */
    private ToolOutputResult outputResult;
    
    /**
     * 处理耗时（秒）
     */
    private Integer processingTime;
    
    /**
     * 创建时间
     */
    private LocalDateTime createdAt;
    
    /**
     * 更新时间
     */
    private LocalDateTime updatedAt;
    
    /**
     * 工具输出结果（与 getToolHistory 的 outputResult 格式一致：files + fileCount）
     */
    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class ToolOutputResult implements Serializable {
        @Serial
        private static final long serialVersionUID = 1L;

        /**
         * 返回文件信息（fileId、url 等）
         */
        private List<ToolImageResult> files;

        private Integer fileCount;
    }
}

