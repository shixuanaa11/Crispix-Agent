package com.jd.genie.data.entity;

import com.mybatisflex.annotation.Id;
import com.mybatisflex.annotation.Table;
import java.io.Serializable;
import java.time.LocalDateTime;

import java.io.Serial;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 工具表 实体类。
 *
 * @author axuan
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Table("tools")
public class Tools implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 工具ID，如 recraft-crisp-upscale, clarity-upscaler
     */
    @Id
    private String id;

    /**
     * 工具名称
     */
    private String name;

    /**
     * 工具描述
     */
    private String description;

    /**
     * 工具分类
     */
    private String category;

    /**
     * 图标标识
     */
    private String icon;

    /**
     * 状态：1-启用，0-禁用
     */
    private Integer status;

    /**
     * 创建时间
     */
    private LocalDateTime createdAt;

    /**
     * 更新时间
     */
    private LocalDateTime updatedAt;

}
