package com.jd.genie.model.req;

import lombok.Data;

/**
 * 刷新Token请求
 */
@Data
public class RefreshTokenReq {
    /**
     * Refresh Token
     */
    private String refreshToken;
}

