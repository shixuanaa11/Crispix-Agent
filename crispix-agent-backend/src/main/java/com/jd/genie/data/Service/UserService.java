package com.jd.genie.data.Service;

import com.mybatisflex.core.service.IService;
import com.jd.genie.data.entity.User;
import com.jd.genie.data.vo.PageResult;
import com.jd.genie.model.vo.UserAdminVo;

/**
 * 用户表 服务层。
 *
 * @author axuan
 */
public interface UserService extends IService<User> {

    /**
     * 根据手机号获取或创建用户
     * @param phone 手机号
     * @return 用户对象
     */
    User getOrCreateByPhone(String phone);

    /**
     * 根据手机号获取用户
     * @param phone 手机号
     * @return 用户对象，不存在返回null
     */
    User getByPhone(String phone);

    /**
     * 管理员分页查询用户列表（含会员信息、邀请码）
     * @param current 页码
     * @param size 每页条数
     * @param userId 用户ID（可选，模糊）
     * @param phone 手机号（可选，模糊）
     * @param status 状态（可选，0-禁用 1-正常）
     */
    PageResult<UserAdminVo> getUserPageForAdmin(Long current, Long size, String userId, String phone, Integer status);

    /**
     * 更新用户最后登录信息
     * @param userId 用户ID
     * @param loginIp 登录IP
     */
    void updateLastLogin(String userId, String loginIp);

    /**
     * 封禁用户（管理员）
     * @param userId 用户ID
     */
    void banUser(String userId);

    /**
     * 解封用户（管理员）
     * @param userId 用户ID
     */
    void unbanUser(String userId);
}
