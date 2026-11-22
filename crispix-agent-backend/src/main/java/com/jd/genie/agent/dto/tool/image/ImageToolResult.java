package com.jd.genie.agent.dto.tool.image;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serial;
import java.io.Serializable;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ImageToolResult implements Serializable {
    @Serial
    private static final long serialVersionUID = 1L;
    /**
     * 工具名字 作用
     */
    private String commend;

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
