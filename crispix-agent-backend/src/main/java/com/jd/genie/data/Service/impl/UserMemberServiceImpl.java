package com.jd.genie.data.Service.impl;

import com.mybatisflex.core.query.QueryWrapper;
import com.mybatisflex.spring.service.impl.ServiceImpl;
import com.jd.genie.data.entity.UserMember;
import com.jd.genie.data.mapper.UserMemberMapper;
import com.jd.genie.data.Service.UserMemberService;
import org.springframework.stereotype.Service;

import java.util.Collections;
import java.util.List;
import java.util.stream.Collectors;

/**
 * 用户会员表 服务层实现。
 *
 * @author axuan
 */
@Service
public class UserMemberServiceImpl extends ServiceImpl<UserMemberMapper, UserMember> implements UserMemberService {

    @Override
    public UserMember getByUserId(String userId) {
        if (userId == null || userId.isEmpty()) {
            return null;
        }
        QueryWrapper qw = QueryWrapper.create().eq("user_id", userId);
        return getOne(qw);
    }

    @Override
    public List<UserMember> listByUserIds(List<String> userIds) {
        if (userIds == null || userIds.isEmpty()) {
            return Collections.emptyList();
        }
        List<String> nonNull = userIds.stream().filter(id -> id != null && !id.isEmpty()).distinct().collect(Collectors.toList());
        if (nonNull.isEmpty()) {
            return Collections.emptyList();
        }
        QueryWrapper qw = QueryWrapper.create().in("user_id", nonNull);
        return list(qw);
    }
}
