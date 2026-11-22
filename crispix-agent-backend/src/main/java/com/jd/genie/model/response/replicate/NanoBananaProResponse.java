package com.jd.genie.model.response.replicate;

import com.alibaba.fastjson.annotation.JSONField;
import com.jd.genie.model.req.replicate.NanoBananaProReq;
import lombok.Data;

import java.io.Serial;
import java.io.Serializable;
import java.util.Date;

@Data
public class NanoBananaProResponse implements Serializable {
    @Serial
    private static final long serialVersionUID = -7851610376483472103L;
    // 只解析到毫秒精度，忽略纳秒
    @JSONField(format = "yyyy-MM-dd'T'HH:mm:ss.SSS'Z'")
    private Date completedAt;
    // 只解析到毫秒精度，忽略纳秒
    @JSONField(format = "yyyy-MM-dd'T'HH:mm:ss.SSS'Z'")
    private Date createdAt;
    private boolean dataRemoved;
    private String error;
    private String id;
    private NanoBananaProReq.Input input;
    private String logs;
    private Metrics metrics;
    private String output;
    // 只解析到毫秒精度，忽略纳秒
    @JSONField(format = "yyyy-MM-dd'T'HH:mm:ss.SSS'Z'")
    private Date startedAt;
    private String status;
    private Urls urls;
    private String version;
    private String code;


@Data
public static class Metrics {
    private Integer image_count;
    private Double predict_time;
    private Double total_time;
}

@Data
public static class Urls {
    private String get;
    private String cancel;
  }

}