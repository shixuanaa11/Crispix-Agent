package com.jd.genie.data.entity;

import com.mybatisflex.annotation.Id;
import com.mybatisflex.annotation.KeyType;
import com.mybatisflex.annotation.Table;
import java.io.Serializable;
import java.time.LocalDateTime;

import java.io.Serial;

import com.mybatisflex.core.keygen.KeyGenerators;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 工具历史记录表 实体类。
 *
 * @author axuan
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Table("tool_history")
public class ToolHistory implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    @Id(keyType=KeyType.Generator, value= KeyGenerators.flexId)
    private Long id;

    /**
     * 用户ID
     */
    private String userId;

    /**
     * 工具ID
     */
    private String toolId;

    /**
     * 任务ID（如果使用异步任务）
     */
    private String taskId;

    /**
     * 状态：0-处理中，1-成功，2-失败
     */
    private Integer status;

    /**
     * 错误信息（如果失败）
     */
    private String errorMessage;

    /**
     * 输入参数，JSON格式存储（包含fileId数组）
     */
    private String inputParams;

    /**
     * 输出结果，JSON格式存储（包含fileId数组）
     */
    private String outputResult;

    /**
     * 输入文件数量
     */
    private Integer inputFileCount;

    /**
     * 输出文件数量
     */
    private Integer outputFileCount;

    /**
     * 处理耗时（秒）
     */
    private Integer processingTime;

    /**
     * 是否公开：0-否（仅本人可看），1-是
     */
    private Integer isPublic;

    /**
     * 创建时间
     */
    private LocalDateTime createdAt;

    /**
     * 更新时间
     */
    private LocalDateTime updatedAt;

}
