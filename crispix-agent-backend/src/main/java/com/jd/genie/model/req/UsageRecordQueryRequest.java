package com.jd.genie.model.req;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serial;
import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * 统一使用记录查询请求
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class UsageRecordQueryRequest implements Serializable {
    
    @Serial
    private static final long serialVersionUID = 1L;
    
    /**
     * 用户ID
     */
    private String userId;
    
    /**
     * 来源类型（可选，0-工具调用，1-智能体调用，目前只支持0）
     */
    private Integer sourceType;
    
    /**
     * 工具ID（可选，用于工具详情页按工具筛选历史记录）
     */
    private String toolId;

    /**
     * 模型名字（可选，工具名称）
     */
    private String modelName;
    
    /**
     * 分类（可选）
     */
    private String category;
    
    /**
     * 是否成功（可选，0-失败，1-成功）
     */
    private Integer isSuccess;
    
    /**
     * 开始时间（可选）
     */
    private LocalDateTime startTime;
    
    /**
     * 结束时间（可选）
     */
    private LocalDateTime endTime;
    
    /**
     * 页码
     */
    private Integer pageNum = 1;
    
    /**
     * 每页大小
     */
    private Integer pageSize = 20;
}

