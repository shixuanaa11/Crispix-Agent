package com.jd.genie.service.impl;

import com.jd.genie.data.Service.UserMemberService;
import com.jd.genie.data.entity.UserMember;
import com.jd.genie.model.enums.MemberLevel;
import com.jd.genie.service.MemberService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;

/**
 * 会员服务实现（基于 user_member 表，支持会员到期时间）
 */
@Slf4j
@Service
public class MemberServiceImpl implements MemberService {

    @Autowired
    private UserMemberService userMemberService;

    @Override
    public MemberLevel getMemberLevel(String userId) {
        UserMember um = userMemberService.getByUserId(userId);
        if (um == null) {
            return MemberLevel.NONE;
        }
        // 已过期视为非会员
        if (um.getMemberExpireAt() != null && um.getMemberExpireAt().isBefore(LocalDateTime.now())) {
            return MemberLevel.NONE;
        }
        return MemberLevel.getByCode(um.getMemberLevel());
    }

    @Override
    public boolean isMember(String userId) {
        return getMemberLevel(userId).isMember();
    }

    @Override
    public boolean isVip(String userId) {
        return getMemberLevel(userId).isVip();
    }

    @Override
    public LocalDateTime getMemberExpireAt(String userId) {
        UserMember um = userMemberService.getByUserId(userId);
        if (um == null) {
            return null;
        }
        if (um.getMemberExpireAt() != null && um.getMemberExpireAt().isBefore(LocalDateTime.now())) {
            return null; // 已过期不返回
        }
        return um.getMemberExpireAt(); // 永久会员也为 null
    }
}

