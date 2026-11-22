package com.jd.genie.model.req.replicate;

import lombok.Data;

import java.io.Serial;
import java.io.Serializable;
import java.util.List;

/**
 * SeedDream 4.5 图像生成与编辑请求
 */
@Data
public class SeedDreamReq implements Serializable {
    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 输入参数
     */
    private Input input;

    @Data
    public static class Input implements Serializable {
        @Serial
        private static final long serialVersionUID = 1L;

        /**
         * 提示词（描述要生成或编辑的内容）
         */
        private String prompt;

        /**
         * 参考图数组（List of image URL），可以是多张图片，每个元素是图片URL字符串
         */
        private List<String> image_input;

        /**
         * 图像分辨率：可选custom 、2K（2048 像素）或 4K（4096 像素）
         * 若选择 "custom" 请以 "宽x高" 的像素格式提供具体尺寸（例如 "1920x1080"）
         * 默认值：1k
         */
        private String size = "2K";

        /**
         * 高度 1024-4096
         */
//        private Integer height;

        /**
         * 宽度 1024-4096
         */
//        private Integer width;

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
        private String aspect_ratio = "match_input_image";

        /**
         * 组图像生成模式。“禁用”会生成一张图片。“自动”让模型决定是否生成多个相关图像（例如故事场景、角色变化）。
         */
        private String sequential_image_generation = "disabled";

        /**
         * 最大生成张数，默认 1
         */
        private Integer max_images = 1;
    }
}
