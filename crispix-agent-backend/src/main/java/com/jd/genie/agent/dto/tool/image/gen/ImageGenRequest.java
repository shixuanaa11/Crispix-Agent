package com.jd.genie.agent.dto.tool.image.gen;

import lombok.Data;

import java.io.Serial;
import java.io.Serializable;

@Data
public class ImageGenRequest implements Serializable {
    @Serial
    private static final long serialVersionUID = -6111834359914641568L;


    private Input input;

    @Data
    public static class Input implements Serializable {
        @Serial
        private static final long serialVersionUID = 1405075809459425977L;
        /**
         * 提示词
         */
        private String prompt;

        /**
         * 大小.默认2k 参数1k 2k 4k custom自定义,自定义才可以使用宽高
         */
        private String size;

        /**
         * 宽度 范围 0-4096
         */
        private Integer width;

        /**
         * 高度 范围 0-4096
         */
        private Integer height;

        /**
         * 最大生成张数
         */
        private Integer max_images=1;

        /**
         * 生成图像的比例
         */
        private String aspect_ratio;


        private String sequential_image_generation="disabled";


    }
}
