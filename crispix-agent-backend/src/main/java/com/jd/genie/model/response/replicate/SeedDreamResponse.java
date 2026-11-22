package com.jd.genie.model.response.replicate;

import com.alibaba.fastjson.annotation.JSONField;
import com.jd.genie.model.req.replicate.SeedDreamReq;
import lombok.Data;

import java.util.Date;
import java.util.List;

/**
 * SeedDream 4.5 图像生成与编辑响应
 */
@Data
public class SeedDreamResponse {
    @JSONField(format = "yyyy-MM-dd'T'HH:mm:ss.SSS'Z'")
    private Date completedAt;
    @JSONField(format = "yyyy-MM-dd'T'HH:mm:ss.SSS'Z'")
    private Date createdAt;
    private boolean dataRemoved;
    private String error;
    private String id;
    private SeedDreamReq.Input input;
    private String logs;
    private Metrics metrics;
    /**
     * 输出图像URL数组
     */
    private List<String> output;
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
