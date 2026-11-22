package com.jd.genie.data.Service.impl;

import com.jd.genie.data.entity.LoginLog;
import com.jd.genie.data.Service.LoginLogService;
import com.jd.genie.data.mapper.LoginLogMapper;
import com.jd.genie.data.vo.PageResult;
import com.jd.genie.util.IpUtil;
import com.jd.genie.util.UserAgentUtil;
import com.mybatisflex.core.paginate.Page;
import com.mybatisflex.core.query.QueryWrapper;
import com.mybatisflex.spring.service.impl.ServiceImpl;
import jakarta.servlet.http.HttpServletRequest;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;

/**
 * 登录日志表 服务层实现。
 *
 * @author axuan
 */
@Slf4j
@Service
public class LoginLogServiceImpl extends ServiceImpl<LoginLogMapper, LoginLog> implements LoginLogService {

    @Override
    @Async
    public void recordLogin(String userId, String phone, Integer loginType, 
                           HttpServletRequest request, boolean success, String failReason) {
        try {
            String ip = IpUtil.getClientIp(request);
            String userAgent = request.getHeader("User-Agent");
            
            UserAgentUtil.UserAgentInfo uaInfo = UserAgentUtil.parse(userAgent);
            
            LoginLog loginLog = LoginLog.builder()
                    .userId(userId)
                    .phone(phone)
                    .loginType(loginType)
                    .loginIp(ip)
                    .userAgent(userAgent)
                    .deviceType(uaInfo.getDeviceType())
                    .browser(uaInfo.getBrowser())
                    .os(uaInfo.getOs())
                    .status(success ? 1 : 0)
                    .failReason(failReason)
                    .loginTime(LocalDateTime.now())
                    .build();
            
            this.save(loginLog);
            
            log.info("登录日志记录成功: userId={}, phone={}, success={}",
                userId, phone, success);
        } catch (Exception e) {
            log.error("登录日志记录失败: userId={}, phone={}", userId, phone, e);
        }
    }

    @Override
    public PageResult<LoginLog> getLoginLogPageForAdmin(Long current, Long size, String userId, String phone, Integer status) {
        if (current == null || current < 1) current = 1L;
        if (size == null || size < 1) size = 10L;
        QueryWrapper qw = QueryWrapper.create();
        if (userId != null && !userId.trim().isEmpty()) {
            qw.eq("user_id", userId.trim());
        }
        if (phone != null && !phone.trim().isEmpty()) {
            qw.like("phone", phone.trim());
        }
        if (status != null) {
            qw.eq("status", status);
        }
        qw.orderBy("login_time", false);
        Page<LoginLog> page = Page.of(current, size);
        Page<LoginLog> result = this.page(page, qw);
        return PageResult.<LoginLog>builder()
                .records(result.getRecords())
                .total(result.getTotalRow())
                .current(result.getPageNumber())
                .size(result.getPageSize())
                .pages(result.getTotalPage())
                .build();
    }
}
