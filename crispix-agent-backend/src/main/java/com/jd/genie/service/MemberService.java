package com.jd.genie.service;

import com.jd.genie.model.enums.MemberLevel;

import java.time.LocalDateTime;

/**
 * 会员服务接口（基于 user_member 表，支持会员到期时间）
 */
public interface MemberService {

    /**
     * 获取用户会员等级
     * @param userId 用户ID
     * @return 会员等级
     */
    MemberLevel getMemberLevel(String userId);

    /**
     * 判断是否是会员
     * @param userId 用户ID
     * @return true-是会员，false-不是会员
     */
    boolean isMember(String userId);

    /**
     * 判断是否是高级会员
     * @param userId 用户ID
     * @return true-是高级会员，false-不是高级会员
     */
    boolean isVip(String userId);

    /**
     * 获取会员到期时间
     * @param userId 用户ID
     * @return 到期时间；非会员、已过期或永久会员返回 null
     */
    LocalDateTime getMemberExpireAt(String userId);
}
