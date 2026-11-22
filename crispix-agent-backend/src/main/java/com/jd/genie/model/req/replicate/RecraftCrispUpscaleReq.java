package com.jd.genie.model.req.replicate;

import lombok.Data;
import java.io.Serial;
import java.io.Serializable;

/**
 * Recraft Crisp Upscale 图像清晰度增强请求
 */
@Data
public class RecraftCrispUpscaleReq implements Serializable {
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
         * 图片URL
         */
        private String image;
        
        /**
         * 放大倍数（可选）
         */
        private Integer scale;
        
        /**
         * 其他参数根据 Replicate API 文档添加
         */
    }
}

