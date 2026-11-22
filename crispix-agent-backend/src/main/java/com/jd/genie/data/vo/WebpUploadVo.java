package com.jd.genie.data.vo;


import lombok.Data;

import java.io.Serial;
import java.io.Serializable;

/**
 * 图片转 WebP 上传接口返回
 */
@Data
public class WebpUploadVo implements Serializable {
    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 转换后的 WebP 图片访问 URL
     */

    private String url;
}
