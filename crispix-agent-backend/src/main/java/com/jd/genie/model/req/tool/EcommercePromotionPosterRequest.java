package com.jd.genie.model.req.tool;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serial;
import java.io.Serializable;

/**
 * 电商宣传海报工具请求（nano-banana pro）
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class EcommercePromotionPosterRequest implements Serializable {
    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 参考图 fileId（必填）
     */
    private String fileId;

    /**
     * 长宽比，如 "1:1"、"16:9" 等
     */
    private String aspectRatio;

    /**
     * 输出格式，如 "jpg"、"png"
     */
    private String outputFormat;

    /**
     * 额外描述，追加到固定提示词后
     */
    private String extraDescription;
}
