package com.jd.genie.model.req.tool;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serial;
import java.io.Serializable;

/**
 * 漂浮岛立体模型工具请求
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class FloatingIsland3DModelRequest implements Serializable {
    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 地点/岛屿形状描述（必填），用于替换提示词中的 ${location}
     * 例如：东京、埃菲尔铁塔、中国长城
     */
    private String location;

    /**
     * 参考图 fileId（可选），无则按纯文生图
     */
    private String fileId;

    /**
     * 图像分辨率：可选 custom、2K（2048 像素）或 4K（4096 像素）
     */
    private String size;

    /**
     * 长宽比：
     * - "match_input_image"（适配用户输入图片，默认）
     * - "1:1"（方形）
     * - "4:3"（标准显示器）
     * - "3:4"（竖版）
     * - "16:9"（宽屏）
     * - "9:16"（竖屏/人像）
     * - "3:2"（经典照片）
     * - "2:3"（竖版照片）
     * - "21:9"（超宽屏）
     */
    private String aspectRatio;

    /**
     * 额外描述:对识别的产品进行描述，以便于模型更好的识别
     */
    private String extraDescription;
}
