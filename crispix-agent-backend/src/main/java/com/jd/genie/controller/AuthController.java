package com.jd.genie.controller;

import com.jd.genie.annotation.RateLimit;
import com.jd.genie.common.BaseResponse;
import com.jd.genie.common.ErrorCode;
import com.jd.genie.common.ResultUtils;
import com.jd.genie.data.entity.User;
import com.jd.genie.data.Service.LoginLogService;
import com.jd.genie.data.Service.UserService;
import com.jd.genie.exception.BusinessException;
import com.jd.genie.model.enums.MemberLevel;
import com.jd.genie.model.enums.UserRole;
import com.jd.genie.model.req.LoginByPhoneReq;
import com.jd.genie.model.req.RefreshTokenReq;
import com.jd.genie.model.req.SendSmsReq;
import com.jd.genie.model.vo.CaptchaVo;
import com.jd.genie.model.vo.LoginVo;
import com.jd.genie.service.CaptchaService;
import com.jd.genie.service.MemberService;
import com.jd.genie.service.SmsCodeService;
import com.jd.genie.util.IpUtil;
import com.jd.genie.util.JwtUtil;
import jakarta.servlet.http.HttpServletRequest;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.*;

import static com.jd.genie.util.IpUtil.getClientIp;

@Slf4j
@RestController
@RequestMapping("/auth")
public class AuthController {
    
    @Autowired
    private CaptchaService captchaService;
    
    @Autowired
    private SmsCodeService smsCodeService;
    
    @Autowired
    private UserService userService;
    
    @Autowired
    private MemberService memberService;
    
    @Autowired
    private JwtUtil jwtUtil;
    
    @Autowired
    private LoginLogService loginLogService;
    
    /**
     * 获取图形验证码
     */
    @GetMapping("/captcha")
    public BaseResponse<CaptchaVo> getCaptcha() {
        CaptchaVo captchaVo = captchaService.generateCaptcha();
        return ResultUtils.success(captchaVo);
    }
    
    /**
     * 发送短信验证码
     */
    @PostMapping("/sms/send")
    @RateLimit(limit = 10, window = 60, keyType = RateLimit.LimitKeyType.IP,
               message = "请求过于频繁，请稍后再试")
    public BaseResponse<String> sendSmsCode(@RequestBody SendSmsReq req) {
        smsCodeService.sendSmsCode(req.getPhone(), req.getCaptchaId(), req.getCaptchaCode());
        return ResultUtils.success("验证码已发送");
    }
    
    /**
     * 手机号验证码登录
     */
    @PostMapping("/login/phone")
    @RateLimit(limit = 10, window = 300, keyType = RateLimit.LimitKeyType.IP,
               message = "登录尝试次数过多，请5分钟后再试")
    public BaseResponse<LoginVo> loginByPhone(@RequestBody LoginByPhoneReq req, 
                                             HttpServletRequest request) {
        try {
            // 1. 验证短信验证码
            if (!smsCodeService.verifyCode(req.getPhone(), req.getCode())) {
                loginLogService.recordLogin(null, req.getPhone(), 1, request, false, "验证码错误");
                throw new BusinessException(ErrorCode.PARAMS_ERROR, "验证码错误或已过期");
            }
            
            // 2. 获取或创建用户（默认普通用户）
            User user = userService.getOrCreateByPhone(req.getPhone());
            
            // 3. 检查用户状态
            if (user.getStatus() == 0) {
                loginLogService.recordLogin(user.getUserId(), req.getPhone(), 1, request, false, "账号已禁用");
                throw new BusinessException(ErrorCode.ACCOUNT_FORBIDDEN, "账号已被禁用");
            }
            
            // 4. 获取会员信息
            MemberLevel memberLevel = memberService.getMemberLevel(user.getUserId());
            
            // 5. 生成Token（包含角色信息）
            JwtUtil.TokenPair tokenPair = jwtUtil.generateTokenPair(
                user.getUserId(), "phone", user.getRole());
            
            // 6. 更新用户最后登录信息
            userService.updateLastLogin(user.getUserId(), getClientIp(request));
            
            // 7. 记录登录日志
            loginLogService.recordLogin(user.getUserId(), req.getPhone(), 1, request, true, null);
            
            // 8. 构建返回结果
            UserRole userRole = UserRole.getByCode(user.getRole());
            LoginVo loginVo = buildLoginVo(user, userRole, memberLevel, tokenPair);
            
            return ResultUtils.success(loginVo);
            
        } catch (BusinessException e) {
            loginLogService.recordLogin(null, req.getPhone(), 1, request, false, e.getMessage());
            throw e;
        }
    }
    
    /**
     * 刷新Token
     */
    @PostMapping("/token/refresh")
    public BaseResponse<LoginVo> refreshToken(@RequestBody RefreshTokenReq req) {
        try {
            // 1. 验证并获取用户ID（会删除旧的Refresh Token）
            String userId = jwtUtil.refreshTokenAndGetUserId(req.getRefreshToken());
            
            // 2. 重新获取用户信息
            User user = userService.getById(userId);
            if (user == null) {
                throw new BusinessException(ErrorCode.NO_LOGIN, "用户不存在");
            }
            
            // 3. 检查用户状态
            if (user.getStatus() == 0) {
                throw new BusinessException(ErrorCode.ACCOUNT_FORBIDDEN, "账号已被禁用");
            }
            
            // 4. 获取用户角色和会员信息
            UserRole userRole = UserRole.getByCode(user.getRole());
            MemberLevel memberLevel = memberService.getMemberLevel(userId);
            
            // 5. 生成新的Token对（使用最新的用户信息）
            JwtUtil.TokenPair tokenPair = jwtUtil.generateTokenPair(
                user.getUserId(), "refresh", user.getRole());
            
            // 6. 使用统一的buildLoginVo方法构建返回结果（保持与登录接口一致）
            LoginVo loginVo = buildLoginVo(user, userRole, memberLevel, tokenPair);
            
            return ResultUtils.success(loginVo);
        } catch (RuntimeException e) {
            throw new BusinessException(ErrorCode.NO_LOGIN, e.getMessage());
        }
    }
    
    /**
     * 登出
     */
    @PostMapping("/logout")
    public BaseResponse<String> logout(HttpServletRequest request) {
        String token = request.getHeader("Authorization");
        if (token != null && token.startsWith("Bearer ")) {
            token = token.substring(7);
            jwtUtil.blacklistToken(token); // 加入黑名单
        }
        return ResultUtils.success("登出成功");
    }
    
    /**
     * 构建登录返回VO
     */
    private LoginVo buildLoginVo(User user, UserRole userRole, MemberLevel memberLevel, 
                                 JwtUtil.TokenPair tokenPair) {
        LoginVo loginVo = new LoginVo();
        loginVo.setAccessToken(tokenPair.getAccessToken());
        loginVo.setRefreshToken(tokenPair.getRefreshToken());
        loginVo.setUserId(user.getUserId());
        loginVo.setPhone(user.getPhone());
        loginVo.setNickname(user.getNickname());
        loginVo.setRole(user.getRole());
        loginVo.setRoleName(userRole.getName());
        loginVo.setIsAdmin(userRole.isAdmin());

        loginVo.setMemberLevel(memberLevel.getCode());
        loginVo.setMemberLevelName(memberLevel.getName());
        loginVo.setIsMember(memberService.isMember(user.getUserId()));
        loginVo.setMemberExpireAt(memberService.getMemberExpireAt(user.getUserId()));

        // TODO: 会员调用次数统计（待会员表实现后添加）
        // loginVo.setAgentTotalCalls(...);
        // loginVo.setAgentRemainingCalls(...);
        // loginVo.setToolTotalCalls(...);
        // loginVo.setToolRemainingCalls(...);
        
        return loginVo;
    }
}

