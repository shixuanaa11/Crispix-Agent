package com.jd.genie.controller;

import com.jd.genie.annotation.RequireAdmin;
import com.jd.genie.common.BaseResponse;
import com.jd.genie.common.ResultUtils;
import com.jd.genie.data.Service.LoginLogService;
import com.jd.genie.data.Service.UserService;
import com.jd.genie.data.entity.LoginLog;
import com.jd.genie.data.vo.PageResult;
import com.jd.genie.model.vo.UserAdminVo;
import com.jd.genie.model.req.UsageRecordQueryRequest;
import com.jd.genie.model.response.usage.UsageRecordResponse;
import com.jd.genie.service.ToolService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDateTime;

/**
 * 管理员接口：用户账号、登录日志、功能使用详情
 */
@Slf4j
@RestController
@RequestMapping("/admin")
public class AdminController {

    @Autowired
    private UserService userService;

    @Autowired
    private LoginLogService loginLogService;

    @Autowired
    private ToolService toolService;

    /**
     * 用户账号列表（含 user 表 + 会员信息 + 邀请码）
     * GET /admin/users?current=1&size=10&phone=xxx&status=1
     */
    @GetMapping("/users")
    @RequireAdmin(name = "查询用户列表")
    public BaseResponse<PageResult<UserAdminVo>> getUserList(
            @RequestParam(value = "current", defaultValue = "1") Long current,
            @RequestParam(value = "size", defaultValue = "10") Long size,
            @RequestParam(value = "userId", required = false) String userId,
            @RequestParam(value = "phone", required = false) String phone,
            @RequestParam(value = "status", required = false) Integer status) {
        PageResult<UserAdminVo> result = userService.getUserPageForAdmin(current, size, userId, phone, status);
        return ResultUtils.success(result);
    }

    /**
     * 封禁用户（将用户状态设为禁用，仅管理员）
     * POST /admin/users/{userId}/ban
     */
    @PostMapping("/users/{userId}/ban")
    @RequireAdmin(name = "封禁用户")
    public BaseResponse<String> banUser(@PathVariable String userId) {
        userService.banUser(userId);
        return ResultUtils.success("封禁成功");
    }

    /**
     * 解封用户（将用户状态恢复为正常，仅管理员）
     * POST /admin/users/{userId}/unban
     */
    @PostMapping("/users/{userId}/unban")
    @RequireAdmin(name = "解封用户")
    public BaseResponse<String> unbanUser(@PathVariable String userId) {
        userService.unbanUser(userId);
        return ResultUtils.success("解封成功");
    }

    /**
     * 登录日志列表（login_log 表分页）
     * GET /admin/login-logs?current=1&size=10&userId=xxx&phone=xxx&status=1
     */
    @GetMapping("/login-logs")
    @RequireAdmin(name = "查询登录日志")
    public BaseResponse<PageResult<LoginLog>> getLoginLogList(
            @RequestParam(value = "current", defaultValue = "1") Long current,
            @RequestParam(value = "size", defaultValue = "10") Long size,
            @RequestParam(value = "userId", required = false) String userId,
            @RequestParam(value = "phone", required = false) String phone,
            @RequestParam(value = "status", required = false) Integer status) {
        PageResult<LoginLog> result = loginLogService.getLoginLogPageForAdmin(current, size, userId, phone, status);
        return ResultUtils.success(result);
    }

    /**
     * 功能使用详情（usage_record 表分页，不传 userId 则查全部）
     * GET /admin/usage/records?pageNum=1&pageSize=20&userId=xxx&toolId=xxx&...
     */
    @GetMapping("/usage/records")
    @RequireAdmin(name = "查询功能使用详情")
    public BaseResponse<PageResult<UsageRecordResponse>> getUsageRecords(
            @RequestParam(value = "pageNum", required = false) Integer pageNum,
            @RequestParam(value = "pageSize", required = false) Integer pageSize,
            @RequestParam(value = "userId", required = false) String userId,
            @RequestParam(value = "sourceType", required = false) Integer sourceType,
            @RequestParam(value = "toolId", required = false) String toolId,
            @RequestParam(value = "modelName", required = false) String modelName,
            @RequestParam(value = "category", required = false) String category,
            @RequestParam(value = "isSuccess", required = false) Integer isSuccess,
            @RequestParam(value = "startTime", required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) LocalDateTime startTime,
            @RequestParam(value = "endTime", required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) LocalDateTime endTime) {
        UsageRecordQueryRequest request = UsageRecordQueryRequest.builder()
                .pageNum(pageNum != null ? pageNum : 1)
                .pageSize(pageSize != null ? pageSize : 20)
                .userId(userId)
                .sourceType(sourceType)
                .toolId(toolId)
                .modelName(modelName)
                .category(category)
                .isSuccess(isSuccess)
                .startTime(startTime)
                .endTime(endTime)
                .build();
        PageResult<UsageRecordResponse> result = toolService.getUsageRecordsForAdmin(request);
        return ResultUtils.success(result);
    }
}
