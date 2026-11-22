package com.jd.genie.model.req.tool;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serial;
import java.io.Serializable;

/**
 * 角色设定图工具请求
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class CharacterSettingSheetRequest implements Serializable {
    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 参考图 fileId（必填）
     */
    private String fileId;

    /**
     * 额外描述:对识别的产品进行描述，以便于模型更好的识别
     */
    private String extraDescription;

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
     * 输出格式
     */
    private String outputFormat;

}
