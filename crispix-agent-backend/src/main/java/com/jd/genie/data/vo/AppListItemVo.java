package com.jd.genie.data.vo;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serial;
import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * 项目列表项VO
 * 用于项目列表展示，包含项目的基本信息
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class AppListItemVo implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 项目ID
     */
    private String appId;

    /**
     * 项目标题
     */
    private String title;

    /**
     * 用户初始提问内容（摘要，可截取前N个字符）
     */
    private String initialQuery;

    /**
     * 项目创建时间
     */
    private LocalDateTime createdAt;

    /**
     * 项目最后更新时间
     */
    private LocalDateTime updatedAt;

    /**
     * 项目所属用户ID
     */
    private String userId;
}

