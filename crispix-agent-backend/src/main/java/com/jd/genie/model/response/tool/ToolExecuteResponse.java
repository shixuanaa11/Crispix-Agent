package com.jd.genie.model.response.tool;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serial;
import java.io.Serializable;
import java.util.Map;

/**
 * 工具执行响应
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ToolExecuteResponse implements Serializable {
    
    @Serial
    private static final long serialVersionUID = 1L;
    
    /**
     * 任务ID，用于查询状态
     */
    private String taskId;
    
    /**
     * 工具ID
     */
    private String toolId;
    
    /**
     * 状态：pending-处理中，success-成功，failed-失败
     */
    private String status;
    
    /**
     * 提示信息
     */
    private String message;
    
    /**
     * 执行结果（成功时包含）
     * 包含 fileIds 数组和 fileCount
     */
    private Map<String, Object> result;
}

