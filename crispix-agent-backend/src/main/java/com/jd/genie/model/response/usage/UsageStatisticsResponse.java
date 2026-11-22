package com.jd.genie.model.response.usage;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serial;
import java.io.Serializable;
import java.util.List;
import java.util.Map;

/**
 * 使用统计响应
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class UsageStatisticsResponse implements Serializable {
    
    @Serial
    private static final long serialVersionUID = 1L;
    
    /**
     * 总使用次数
     */
    private Integer totalCount;
    
    /**
     * 成功次数
     */
    private Integer successCount;
    
    /**
     * 失败次数
     */
    private Integer failedCount;
    
    /**
     * 按分类统计
     */
    private Map<String, Integer> categoryCount;
    
    /**
     * 按模型统计
     */
    private Map<String, Integer> modelCount;
    
    /**
     * 每日使用情况
     */
    private List<DailyUsage> dailyUsage;
    
    /**
     * 每日使用情况
     */
    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class DailyUsage implements Serializable {
        @Serial
        private static final long serialVersionUID = 1L;
        
        /**
         * 日期
         */
        private String date;
        
        /**
         * 使用次数
         */
        private Integer count;
        
        /**
         * 成功次数
         */
        private Integer successCount;
    }
}

