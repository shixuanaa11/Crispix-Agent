package com.jd.genie.model.req.replicate;

import lombok.Data;

import java.io.Serial;
import java.io.Serializable;
@Data
public class QwenLayeredReq implements Serializable{
    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 输入参数
     */
    private Input input;


    /**
     *   "image": "https://replicate.delivery/pbxt/OGJVQUlkQmQSozG4vxiA5NKCveSE3mAJDppBHrs1Smp2G23p/office-split.png",
     *   "go_fast": true,
     *   "num_layers": 4,
     *   "description": "auto",
     *   "output_format": "webp",
     *   "output_quality": 95
     */

    @Data
    public static class Input implements Serializable {
        @Serial
        private static final long serialVersionUID = 1L;

        /**
         * 图片URL
         */
        private String image;

        /**
         * 解析的图层数
         */
        private Integer num_layers;

        /**
         * 描述默认auto
         */
        private String description="auto";

        /**
         * 生成格式
         */
        private String output_format;

        /**
         * 生成质量
         */
        private Integer output_quality=100;



    }
}
