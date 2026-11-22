package com.jd.genie.model.req;

import lombok.Data;

/**
 * 生成邀请码请求
 */
@Data
public class GenerateInviteCodeReq {
    /**
     * 生成数量（默认1个）
     */
    private Integer count = 1;
    
    /**
     * 邀请码可被使用的天数（null表示永不过期）
     */
    private Integer expireDays;

    /**
     * 激活后会员有效天数（null表示永久会员）
     */
    private Integer memberDurationDays;
}

