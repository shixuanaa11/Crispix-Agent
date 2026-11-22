package com.jd.genie.model.req.replicate;

import lombok.Data;

import java.io.Serial;
import java.io.Serializable;
import java.util.List;

@Data
public class NanoBanana2Req implements Serializable {
    @Serial
    private static final long serialVersionUID = 1L;


    private Input input;

    @Data
    public static class Input implements Serializable {
        @Serial
        private static final long serialVersionUID = 1L;
        /**
         * 提示词
         */
        private String prompt;

        /**
         * 参考图数组（字符串数组，每个元素是图片URL）
         */
        private List<String> image_input;
        /**
         * 生成格式
         */
        private String output_format="jpg";

        /**
         * aspect_ratio
         */
        private String aspect_ratio;

        /**
         * 分辨率 可选：1K 2K 4K，默认2K
         */
        private String resolution="2K";

        private String safety_filter_level="block_only_high";

        /**
         * 开启谷歌搜索
         */
        private boolean google_search=true;

        /**
         * 图片搜索（不支持默认为空）
         */
        private boolean image_search=false;

    }
}
