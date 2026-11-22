package com.jd.genie.agent.dto.tool;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ToolStreamingResponse {
    
    /**
     * 请求ID
     */
    private String requestId;
    
    /**
     * 响应数据
     */
    private Object data;
    
    /**
     * 是否为最终结果
     */
    private Boolean isFinal;


    /**
     * task
     */
    private String task;
}
