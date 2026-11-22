package com.jd.genie.model.req.tool;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serial;
import java.io.Serializable;

/**
 * 人物转手办工具请求
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class CharacterToFigurineRequest implements Serializable {
    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 参考人物图 fileId（必填）
     */
    private String fileId;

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
     * 使用模型：
     * banana
     * seedDream
     */
    private String model;

    /**
     * 额外描述
     */
    private String extraDescription;

    /**
     * 输出格式 （banana独有）
     */
    private String outputFormat;

    /**
     * 图像分辨率：可选 2K（2048 像素）或 4K（4096 像素），默认 2K(seedDream独有)
     */
    private String size;
}
