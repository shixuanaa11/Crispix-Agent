package com.jd.genie.model.req.tool;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serial;
import java.io.Serializable;

/**
 * Clarity Upscaler 工具请求
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ClarityUpscalerRequest implements Serializable {
    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 图片 fileId
     */
    private String fileId;

    /**
     * 输出格式
     */
    private String outputFormat;

}

