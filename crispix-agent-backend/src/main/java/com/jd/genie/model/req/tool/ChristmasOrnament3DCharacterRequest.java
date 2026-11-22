package com.jd.genie.model.req.tool;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serial;
import java.io.Serializable;

/**
 * 圣诞装饰品3D人物工具请求
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ChristmasOrnament3DCharacterRequest implements Serializable {
    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 参考人物图 fileId（必填）
     */
    private String fileId;

    /**
     * 图像分辨率：可选 custom、2K（2048 像素）或 4K（4096 像素），默认 2K
     */
    private String size;

    /**
     * 长宽比：不传则默认 match_input_image
     */
    private String aspectRatio;

    /**
     * 额外描述:对识别的产品进行描述，以便于模型更好的识别
     */
    private String extraDescription;

}

