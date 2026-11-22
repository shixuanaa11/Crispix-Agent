package com.jd.genie.model.req;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serial;
import java.io.Serializable;

/**
 * 工具历史记录查询请求（支持创建时间范围、toolId、status 筛选）
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ToolHistoryQueryRequest implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 工具ID（可与路径中的 toolId 一致，用于筛选）
     */
    private String toolId;

    /**
     * 创建时间起始（可选，ISO 格式如 2025-01-01T00:00:00）
     */
    private String createTimeStart;

    /**
     * 创建时间结束（可选，ISO 格式如 2025-01-31T23:59:59）
     */
    private String createTimeEnd;

    /**
     * 状态筛选（可选）：0-处理中，1-成功，2-失败
     */
    private Integer status;

    /**
     * 页码
     */
    private Integer pageNum = 1;

    /**
     * 每页大小
     */
    private Integer pageSize = 20;
}
