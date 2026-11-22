package com.jd.genie.model.req;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serial;
import java.io.Serializable;
import java.util.Map;

/**
 * 工具执行请求
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ToolExecuteRequest implements Serializable {
    
    @Serial
    private static final long serialVersionUID = 1L;
    
    /**
     * 工具ID（枚举值）
     */
    private String toolId;
    
    /**
     * 用户ID
     */
    private String userId;
    
    /**
     * 工具参数
     * 注意：输入参数中的图片应使用fileId（如：file_xxx），而不是URL
     * 例如：{"image": "file_abc123"} 或 {"images": ["file_abc123", "file_def456"]}
     */
    private Map<String, Object> params;
}

