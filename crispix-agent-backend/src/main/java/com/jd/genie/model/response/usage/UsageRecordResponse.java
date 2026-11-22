package com.jd.genie.model.response.usage;

import com.jd.genie.common.ToolImageResult;
import com.jd.genie.model.response.tool.ToolHistoryDetailResponse;
import com.jd.genie.model.response.tool.ToolStatusResponse;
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
 * 统一使用记录响应
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class UsageRecordResponse implements Serializable {
    
    @Serial
    private static final long serialVersionUID = 1L;


    /**
     * 用户ID（管理员查看时返回）
     */
    private String userId;

    /**
     * 来源类型：0-工具调用，1-智能体调用
     */
    private Integer sourceType;
    
    /**
     * 工具ID（source_type=0时）
     */
    private String toolId;

    
    /**
     * 是否成功
     */
    private Integer isSuccess;

    /**
     * 使用时间
     */
    private LocalDateTime usageTime;
    
    /**
     * 处理耗时（秒）
     */
    private Integer processingTime;

    /**
     * 输出结果
     */
    private ToolOutputResult outputResult;
    
    /**
     * 错误信息（如果失败）
     */
    private String errorMessage;
    
    /**
     * 创建时间
     */
    private LocalDateTime createdAt;

    /**
     * 工具历史记录ID
     */
    private Long toolHistoryId;

    /**
     * 任务ID（来自工具历史表）
     */
    private String taskId;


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

