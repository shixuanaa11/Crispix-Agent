package com.jd.genie.model.response.replicate;

import com.alibaba.fastjson.annotation.JSONField;
import com.jd.genie.model.req.replicate.RecraftCrispUpscaleReq;
import lombok.Data;
import java.io.Serial;
import java.io.Serializable;
import java.util.Date;
import java.util.List;

/**
 * Recraft Crisp Upscale 图像清晰度增强响应
 */
@Data
public class RecraftCrispUpscaleResponse implements Serializable {
    // 只解析到毫秒精度，忽略纳秒
    @JSONField(format = "yyyy-MM-dd'T'HH:mm:ss.SSS'Z'")
    private Date completedAt;
    // 只解析到毫秒精度，忽略纳秒
    @JSONField(format = "yyyy-MM-dd'T'HH:mm:ss.SSS'Z'")
    private Date createdAt;
    private boolean dataRemoved;
    private String error;
    private String id;
    private RecraftCrispUpscaleReq.Input input;
    private String logs;
    private Metrics metrics;
    private String output;
    @JSONField(format = "yyyy-MM-dd'T'HH:mm:ss.SSS'Z'")
    private Date startedAt;
    private String status;
    private Urls urls;
    private String version;
    private String code;



    @Data
    public static class Metrics {
        private Integer imageCount;
        private Double predictTime;
        private Double totalTime;
    }

    @Data
    public static class Urls {
        private String stream;
        private String get;
        private String cancel;
    }
}

