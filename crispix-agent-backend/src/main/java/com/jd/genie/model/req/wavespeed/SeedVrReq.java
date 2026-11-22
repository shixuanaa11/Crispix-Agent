package com.jd.genie.model.req.wavespeed;

import lombok.Data;

import java.io.Serial;
import java.io.Serializable;

@Data
public class SeedVrReq implements Serializable {
    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 上传图片（单张）
     */
    private String image;

    /**
     * 分辨率（可选：2k 4k 8k）
     */
    private String target_resolution;

    /**
     * 输出格式（jepg webp png）
     */
    private String output_format;


}
