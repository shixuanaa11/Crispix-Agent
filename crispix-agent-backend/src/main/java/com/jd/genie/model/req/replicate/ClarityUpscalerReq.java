package com.jd.genie.model.req.replicate;

import lombok.Data;
import java.io.Serial;
import java.io.Serializable;

/**
 * Clarity Upscaler 图像清晰度增强请求
 */
@Data
public class ClarityUpscalerReq implements Serializable {
    @Serial
    private static final long serialVersionUID = -5341380651848178539L;

    private String version= "dfad41707589d68ecdccd1dfa600d55a208f9310748e44bfe35b4a6291453d5e";

    private Input input;


    @Data
    public static class Input implements Serializable {
        @Serial
        private static final long serialVersionUID = -5341380651848178539L;

        /**
         * 输入图像
         */
        private String image;


        /**
         * 输出格式
         */
        private String output_format;

        /**
         * 输出图像大小
         */
        private Integer  scale_factor=2;

        /**
         * 种子值
         */
        private Integer seed = 1337;

        /**
         * 描述词
         */
        private String prompt = "masterpiece, best quality, highres, <lora:more_details:0.5> <lora:SDXLrender_v2.0:1>";

        /**
         * HDR 动态,默认6, try from 3 - 9
         */
        private Integer dynamic = 6;

        /**
         * 使用清晰度固定图像中的手部
         */
        private String handfix = "disabled";

        /**
         * 使用无缝平铺放大图案
         */
        private Boolean pattern = false;
        private Integer sharpen = 0;
        private String sd_model = "juggernaut_reborn.safetensors [338b85bc4f]";
        private String scheduler = "DPM++ 3M SDE Karras";

        /**
         * 创造力
         */
        private Double creativity = 0.35;
        private String lora_links ;
        private Boolean downscaling = false;

        /**
         * 相似度，尝试 0.3 - 1.6
         */
        private Double resemblance = 0.6;
        private Integer tiling_width = 112;
        private Integer tiling_height = 144;
        private String custom_sd_model ;

        /**
         * 负面提示词
         */
        private String negative_prompt = "(worst quality, low quality, normal quality:2) JuggernautNegative-neg";

        /**
         * 降噪步骤数
         */
        private Integer num_inference_steps = 18;

        /**
         * downscaling_resolution
         */
        private Integer downscaling_resolution = 768;
    }
}

