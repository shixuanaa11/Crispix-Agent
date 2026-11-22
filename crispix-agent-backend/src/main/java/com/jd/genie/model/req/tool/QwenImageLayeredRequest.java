package com.jd.genie.model.req.tool;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serial;
import java.io.Serializable;

/**
 * Qwen Image Layered 工具请求
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class QwenImageLayeredRequest implements Serializable {
    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 图片 fileId
     */
    private String fileId;

    /**
     * 解析的图层数（可选）
     */
    private Integer numLayers;

    /**
     * 描述（可选，默认"auto"）
     */
    private String description;

    /**
     * 输出格式（可选，如"webp"）
     */
    private String outputFormat;


}

