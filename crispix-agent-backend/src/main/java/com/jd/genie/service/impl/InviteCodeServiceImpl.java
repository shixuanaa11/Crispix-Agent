package com.jd.genie.service.impl;

import com.jd.genie.common.ErrorCode;
import com.jd.genie.data.Service.UserMemberService;
import com.jd.genie.data.Service.UserService;
import com.jd.genie.data.entity.InviteCode;
import com.jd.genie.data.entity.User;
import com.jd.genie.data.entity.UserMember;
import com.jd.genie.data.vo.PageResult;
import com.jd.genie.exception.BusinessException;
import com.jd.genie.data.mapper.InviteCodeMapper;
import com.jd.genie.model.enums.InviteCodeStatus;
import com.jd.genie.model.enums.MemberLevel;
import com.jd.genie.model.req.ActivateInviteCodeReq;
import com.jd.genie.model.req.GenerateInviteCodeReq;
import com.jd.genie.service.InviteCodeService;
import com.mybatisflex.core.paginate.Page;
import com.mybatisflex.core.query.QueryWrapper;
import com.mybatisflex.spring.service.impl.ServiceImpl;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * 邀请码服务实现类
 */
@Slf4j
@Service
public class InviteCodeServiceImpl extends ServiceImpl<InviteCodeMapper, InviteCode> implements InviteCodeService {
    
    @Autowired
    private UserService userService;

    @Autowired
    private UserMemberService userMemberService;
    
    @Override
    public List<String> generateInviteCodes(GenerateInviteCodeReq req, String adminUserId) {
        int count = req.getCount() == null || req.getCount() <= 0 ? 1 : req.getCount();
        if (count > 100) {
            throw new BusinessException(ErrorCode.PARAMS_ERROR, "一次最多生成100个邀请码");
        }
        
        LocalDateTime expireAt = null;
        if (req.getExpireDays() != null && req.getExpireDays() > 0) {
            expireAt = LocalDateTime.now().plusDays(req.getExpireDays());
        }
        
        List<String> codes = new ArrayList<>();
        List<InviteCode> inviteCodes = new ArrayList<>();
        
        for (int i = 0; i < count; i++) {
            // 生成邀请码：UUID去掉横线，取前16位，转大写
            String code = UUID.randomUUID().toString().replace("-", "").substring(0, 16).toUpperCase();
            
            // 检查是否已存在（理论上不会重复，但为了安全还是检查一下）
            QueryWrapper queryWrapper = QueryWrapper.create()
                    .eq("code", code);
            if (this.count(queryWrapper) > 0) {
                i--; // 重新生成
                continue;
            }
            
            Integer memberDurationDays = (req.getMemberDurationDays() != null && req.getMemberDurationDays() > 0)
                    ? req.getMemberDurationDays() : null;
            InviteCode inviteCode = InviteCode.builder()
                    .code(code)
                    .status(InviteCodeStatus.UNUSED.getCode())
                    .createdBy(adminUserId)
                    .createdAt(LocalDateTime.now())
                    .expireAt(expireAt)
                    .memberDurationDays(memberDurationDays)
                    .build();
            
            inviteCodes.add(inviteCode);
            codes.add(code);
        }
        
        // 批量保存
        this.saveBatch(inviteCodes);
        log.info("管理员 {} 生成了 {} 个邀请码", adminUserId, count);
        
        return codes;
    }
    
    @Override
    @Transactional(rollbackFor = Exception.class)
    public boolean activateInviteCode(ActivateInviteCodeReq req, String userId) {
        if (req.getCode() == null || req.getCode().trim().isEmpty()) {
            throw new BusinessException(ErrorCode.PARAMS_ERROR, "邀请码不能为空");
        }
        
        String code = req.getCode().trim().toUpperCase();
        
        // 1. 查询邀请码
        InviteCode inviteCode = getByCode(code);
        if (inviteCode == null) {
            throw new BusinessException(ErrorCode.INVITE_CODE_INVALID, "邀请码不存在");
        }
        
        // 2. 检查是否已使用
        if (InviteCodeStatus.USED.getCode().equals(inviteCode.getStatus())) {
            throw new BusinessException(ErrorCode.INVITE_CODE_ALREADY_USED, "该邀请码已被使用");
        }
        
        // 3. 检查是否过期
        if (inviteCode.getExpireAt() != null && inviteCode.getExpireAt().isBefore(LocalDateTime.now())) {
            throw new BusinessException(ErrorCode.INVITE_CODE_INVALID, "邀请码已过期");
        }
        
        // 4. 检查用户是否存在
        User user = userService.getById(userId);
        if (user == null) {
            throw new BusinessException(ErrorCode.NULL_ERROR, "用户不存在");
        }

        // 5. 检查用户是否已是未过期会员（已是会员则不允许重复激活）
        UserMember existingMember = userMemberService.getByUserId(userId);
        if (existingMember != null) {
            if (existingMember.getMemberExpireAt() == null || existingMember.getMemberExpireAt().isAfter(LocalDateTime.now())) {
                throw new BusinessException(ErrorCode.PARAMS_ERROR, "您已经是会员，无需重复激活");
            }
        }

        // 6. 更新邀请码状态
        inviteCode.setStatus(InviteCodeStatus.USED.getCode());
        inviteCode.setUsedByUserId(userId);
        inviteCode.setUsedAt(LocalDateTime.now());
        this.updateById(inviteCode);

        // 7. 写入或更新会员表（一用户一条记录）
        LocalDateTime memberExpireAt = null;
        if (inviteCode.getMemberDurationDays() != null && inviteCode.getMemberDurationDays() > 0) {
            memberExpireAt = LocalDateTime.now().plusDays(inviteCode.getMemberDurationDays());
        }
        LocalDateTime now = LocalDateTime.now();
        UserMember userMember = existingMember;
        if (userMember == null) {
            userMember = UserMember.builder()
                    .userId(userId)
                    .memberLevel(MemberLevel.MEMBER.getCode())
                    .inviteCode(code)
                    .memberExpireAt(memberExpireAt)
                    .createdAt(now)
                    .updatedAt(now)
                    .build();
            userMemberService.save(userMember);
        } else {
            // 已过期会员重新激活：更新原记录
            userMember.setMemberLevel(MemberLevel.MEMBER.getCode());
            userMember.setInviteCode(code);
            userMember.setMemberExpireAt(memberExpireAt);
            userMember.setUpdatedAt(now);
            userMemberService.updateById(userMember);
        }

        log.info("用户 {} 成功激活邀请码 {}", userId, code);
        return true;
    }
    
    @Override
    public PageResult<InviteCode> getInviteCodeList(Long current, Long size, Integer status, String code, String usedByUserId) {
        // 参数校验
        if (current == null || current < 1) {
            current = 1L;
        }
        if (size == null || size < 1) {
            size = 10L;
        }
        
        // 构建查询条件
        QueryWrapper queryWrapper = QueryWrapper.create();
        if (status != null) {
            queryWrapper.eq("status", status);
        }
        if (code != null && !code.trim().isEmpty()) {
            queryWrapper.like("code", code.trim().toUpperCase());
        }
        if (usedByUserId != null && !usedByUserId.trim().isEmpty()) {
            queryWrapper.like("used_by_user_id", usedByUserId.trim());
        }
        queryWrapper.orderBy("created_at", false); // 按创建时间倒序
        
        // 执行分页查询
        Page<InviteCode> page = Page.of(current, size);
        Page<InviteCode> result = this.page(page, queryWrapper);
        
        // 构建分页结果
        return PageResult.<InviteCode>builder()
                .records(result.getRecords())
                .total(result.getTotalRow())
                .current(result.getPageNumber())
                .size(result.getPageSize())
                .pages(result.getTotalPage())
                .build();
    }
    
    @Override
    public InviteCode getByCode(String code) {
        QueryWrapper queryWrapper = QueryWrapper.create()
                .eq("code", code);
        return this.getOne(queryWrapper);
    }
    
    @Override
    public boolean validateInviteCode(String code) {
        if (code == null || code.trim().isEmpty()) {
            return false;
        }
        
        InviteCode inviteCode = getByCode(code.trim().toUpperCase());
        if (inviteCode == null) {
            return false;
        }
        
        // 检查是否已使用
        if (InviteCodeStatus.USED.getCode().equals(inviteCode.getStatus())) {
            return false;
        }
        
        // 检查是否过期
        if (inviteCode.getExpireAt() != null && inviteCode.getExpireAt().isBefore(LocalDateTime.now())) {
            return false;
        }
        
        return true;
    }
}
