package com.jd.genie.model.req.tool;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serial;
import java.io.Serializable;

/**
 * 变清晰（SeedVR2）工具请求
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class SeedVr2Request implements Serializable {
    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 图片 fileId（必填）
     */
    private String fileId;

    /** 
     * 目标分辨率：可选 2k、4k、8k
     */
    private String resolution;

    /**
     * 输出格式：可选 jpeg、webp、png
     */
    private String outputFormat;
}
