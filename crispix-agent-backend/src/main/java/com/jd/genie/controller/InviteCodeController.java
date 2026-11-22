package com.jd.genie.controller;

import com.jd.genie.annotation.RequireAdmin;
import com.jd.genie.common.BaseResponse;
import com.jd.genie.common.ResultUtils;
import com.jd.genie.data.entity.InviteCode;
import com.jd.genie.data.vo.PageResult;
import com.jd.genie.model.req.ActivateInviteCodeReq;
import com.jd.genie.model.req.GenerateInviteCodeReq;
import com.jd.genie.service.InviteCodeService;
import jakarta.servlet.http.HttpServletRequest;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.*;

import java.util.List;

/**
 * 邀请码管理控制器
 */
@Slf4j
@RestController
@RequestMapping("/invite-code")
public class InviteCodeController {
    
    @Autowired
    private InviteCodeService inviteCodeService;
    
    /**
     * 生成邀请码（管理员）
     */
    @PostMapping("/generate")
    @RequireAdmin(name = "生成邀请码")
    public BaseResponse<List<String>> generateInviteCodes(
            @RequestBody GenerateInviteCodeReq req,
            HttpServletRequest request) {
        String adminUserId = (String) request.getAttribute("userId");
        List<String> codes = inviteCodeService.generateInviteCodes(req, adminUserId);
        return ResultUtils.success(codes);
    }
    
    /**
     * 查询邀请码列表（管理员）
     */
    @GetMapping("/list")
    @RequireAdmin(name = "查询邀请码列表")
    public BaseResponse<PageResult<InviteCode>> getInviteCodeList(
            @RequestParam(value = "current", defaultValue = "1") Long current,
            @RequestParam(value = "size", defaultValue = "10") Long size,
            @RequestParam(value = "status", required = false) Integer status,
            @RequestParam(value = "code", required = false) String code,
            @RequestParam(value = "usedByUserId", required = false) String usedByUserId) {
        PageResult<InviteCode> result = inviteCodeService.getInviteCodeList(current, size, status, code, usedByUserId);
        return ResultUtils.success(result);
    }
    
    /**
     * 激活邀请码（用户）
     */
    @PostMapping("/activate")
    public BaseResponse<String> activateInviteCode(
            @RequestBody ActivateInviteCodeReq req,
            HttpServletRequest request) {
        String userId = (String) request.getAttribute("userId");
        inviteCodeService.activateInviteCode(req, userId);
        return ResultUtils.success("邀请码激活成功，您已成为会员");
    }
}

