package com.jd.genie.model.req.wavespeed;

import lombok.Data;

import java.io.Serial;
import java.io.Serializable;
import java.util.List;

@Data
public class NanoBananaProReq implements Serializable {
    @Serial
    private static final long serialVersionUID = -6111834359914641568L;

        /**
         * 提示词
         */
        private String prompt;

        /**
         * 参考图数组（字符串数组，每个元素是图片URL）
         */
        private List<String> images;
        /**
         * 生成格式
         */
        private String output_format="jpeg";

        /**
         * aspect_ratio
         */
        private String aspect_ratio;

        /**
         * 分辨率 可选：1K 2K 4K，默认2K
         */
        private String resolution="2k";



}
