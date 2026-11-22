package com.jd.genie.common;

import lombok.Data;

import java.io.Serial;
import java.io.Serializable;

@Data
public class ToolImageResult implements Serializable {
    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 图片Id
     */
    private String fileId;

    /**
     * 图片url
     */
    private String url;

    /**
     * 图片名字
     */
    private String name;

    /**
     * 文件体积
     */
    private Long picSize;

    /**
     * 图片宽度
     */
    private Integer picWidth;

    /**
     * 图片高度
     */
    private Integer picHeight;

    /**
     * 图片比例
     */
    private Double picScale;

    /**
     * 图片格式
     */
    private String picFormat;

    /**
     * 图片颜色
     */
    private String picColor;
}
