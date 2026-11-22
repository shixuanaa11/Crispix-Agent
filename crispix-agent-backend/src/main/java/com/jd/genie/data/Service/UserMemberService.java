package com.jd.genie.data.Service;

import com.mybatisflex.core.service.IService;
import com.jd.genie.data.entity.UserMember;

import java.util.List;

/**
 * 用户会员表 服务层。
 *
 * @author axuan
 */
public interface UserMemberService extends IService<UserMember> {

    /**
     * 根据用户ID查询会员记录（每个用户最多一条）
     */
    UserMember getByUserId(String userId);

    /**
     * 根据用户ID列表批量查询会员记录（用于管理员列表等）
     */
    List<UserMember> listByUserIds(List<String> userIds);
}
