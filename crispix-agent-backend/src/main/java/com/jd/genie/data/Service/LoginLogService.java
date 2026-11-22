package com.jd.genie.data.Service;

import com.mybatisflex.core.service.IService;
import com.jd.genie.data.entity.LoginLog;
import com.jd.genie.data.vo.PageResult;
import jakarta.servlet.http.HttpServletRequest;

/**
 * 登录日志表 服务层。
 *
 * @author axuan
 */
public interface LoginLogService extends IService<LoginLog> {

    /**
     * 记录登录日志（异步执行）
     * @param userId 用户ID（登录失败时可能为空）
     * @param phone 登录手机号
     * @param loginType 登录方式：1-手机号验证码，2-手机号密码
     * @param request HTTP请求
     * @param success 是否成功
     * @param failReason 失败原因
     */
    void recordLogin(String userId, String phone, Integer loginType,
                    HttpServletRequest request, boolean success, String failReason);

    /**
     * 管理员分页查询登录日志
     * @param current 页码
     * @param size 每页条数
     * @param userId 用户ID（可选）
     * @param phone 手机号（可选，模糊）
     * @param status 状态（可选，0-失败 1-成功）
     */
    PageResult<LoginLog> getLoginLogPageForAdmin(Long current, Long size, String userId, String phone, Integer status);
}
