package com.jd.genie.model.req;

import lombok.Data;

/**
 * 激活邀请码请求
 */
@Data
public class ActivateInviteCodeReq {
    /**
     * 邀请码
     */
    private String code;
}

