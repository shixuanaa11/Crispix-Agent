package com.jd.genie.data.entity;

import com.mybatisflex.annotation.Id;
import com.mybatisflex.annotation.KeyType;
import com.mybatisflex.annotation.Table;
import java.io.Serializable;
import java.time.LocalDateTime;

import java.io.Serial;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 统一使用记录表（工具和智能体） 实体类。
 *
 * @author axuan
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Table("usage_record")
public class UsageRecord implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    @Id(keyType = KeyType.Auto)
    private Long id;

    /**
     * 用户ID
     */
    private String userId;

    /**
     * 来源类型：0-工具调用，1-智能体调用（预留）
     */
    private Integer sourceType;

    /**
     * 工具ID（source_type=0时使用）
     */
    private String toolId;

    /**
     * 关联tool_history表的id（source_type=0时使用）
     */
    private Long toolHistoryId;

    /**
     * 会话ID（source_type=1时使用，预留）
     */
    private String conversationId;

    /**
     * 消息段ID（source_type=1时使用，预留）
     */
    private String sessionId;

    /**
     * 消息ID（source_type=1时使用，预留）
     */
    private String messageId;

    /**
     * 智能体类型（source_type=1时使用，预留）
     */
    private Integer agentType;

    /**
     * 模型名字（工具名称或智能体名称）
     */
    private String modelName;

    /**
     * 分类（工具分类或智能体分类）
     */
    private String category;

    /**
     * 是否成功：0-失败，1-成功
     */
    private Integer isSuccess;

    /**
     * 用量（使用次数，默认为1）
     */
    private Integer usageCount;

    /**
     * 使用时间
     */
    private LocalDateTime usageTime;

    /**
     * 错误信息（如果失败）
     */
    private String errorMessage;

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

}
