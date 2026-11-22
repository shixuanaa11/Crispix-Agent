package com.jd.genie.agent.dto.tool.image.gen;

import com.alibaba.fastjson.annotation.JSONField;
import lombok.Data;

import java.io.Serial;
import java.io.Serializable;
import java.util.Date;
import java.util.List;

@Data
public class ImageGenResponse implements Serializable {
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
    private Input input;
    private String logs;
    private Metrics metrics;
    private List<String> output;
    // 只解析到毫秒精度，忽略纳秒
    @JSONField(format = "yyyy-MM-dd'T'HH:mm:ss.SSS'Z'")
    private Date startedAt;
    private String status;
    private Urls urls;
    private String version;



@Data
public static class Input {
   private ImageGenRequest imageGenRequest;
}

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