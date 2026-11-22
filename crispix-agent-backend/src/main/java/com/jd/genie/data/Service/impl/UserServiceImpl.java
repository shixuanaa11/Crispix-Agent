package com.jd.genie.data.Service.impl;

import com.jd.genie.common.ErrorCode;
import com.jd.genie.data.Service.UserMemberService;
import com.jd.genie.data.Service.UserService;
import com.jd.genie.data.entity.User;
import com.jd.genie.data.entity.UserMember;
import com.jd.genie.data.mapper.UserMapper;
import com.jd.genie.data.vo.PageResult;
import com.jd.genie.exception.BesinessException;
import com.jd.genie.model.enums.MemberLevel;
import com.jd.genie.model.enums.UserRole;
import com.jd.genie.model.vo.UserAdminVo;
import com.mybatisflex.core.paginate.Page;
import com.mybatisflex.core.query.QueryWrapper;
import com.mybatisflex.spring.service.impl.ServiceImpl;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * 用户表 服务层实现。
 *
 * @author axuan
 */
@Slf4j
@Service
public class UserServiceImpl extends ServiceImpl<UserMapper, User> implements UserService {

    @Autowired
    private UserMemberService userMemberService;

    @Override
    public User getOrCreateByPhone(String phone) {
        // 查询用户
        QueryWrapper queryWrapper = QueryWrapper.create()
                .eq("phone", phone);
        User user = this.getOne(queryWrapper);
        
        if (user == null) {
            // 创建新用户
            user = User.builder()
                    .userId(UUID.randomUUID().toString().replace("-", ""))
                    .phone(phone)
                    .nickname("用户" + phone.substring(7)) // 使用手机号后4位作为默认昵称
                    .role(UserRole.USER.getCode()) // 默认普通用户
                    .status(1) // 默认正常状态
                    .createdAt(LocalDateTime.now())
                    .updatedAt(LocalDateTime.now())
                    .isDelete(0)
                    .build();
            
            this.save(user);
            log.info("创建新用户: userId={}, phone={}", user.getUserId(), phone);
        }
        
        return user;
    }
    
    @Override
    public User getByPhone(String phone) {
        QueryWrapper queryWrapper = QueryWrapper.create()
                .eq("phone", phone);
        return this.getOne(queryWrapper);
    }

    @Override
    public PageResult<UserAdminVo> getUserPageForAdmin(Long current, Long size, String userId, String phone, Integer status) {
        if (current == null || current < 1) current = 1L;
        if (size == null || size < 1) size = 10L;
        QueryWrapper qw = QueryWrapper.create();
        if (userId != null && !userId.trim().isEmpty()) {
            qw.like("user_id", userId.trim());
        }
        if (phone != null && !phone.trim().isEmpty()) {
            qw.like("phone", phone.trim());
        }
        if (status != null) {
            qw.eq("status", status);
        }
        qw.orderBy("created_at", false);
        Page<User> page = Page.of(current, size);
        Page<User> result = this.page(page, qw);
        List<User> users = result.getRecords();
        List<UserAdminVo> voList = new ArrayList<>();
        if (!users.isEmpty()) {
            List<String> userIds = users.stream().map(User::getUserId).collect(Collectors.toList());
            List<UserMember> members = userMemberService.listByUserIds(userIds);
            Map<String, UserMember> memberMap = members.stream().collect(Collectors.toMap(UserMember::getUserId, m -> m, (a, b) -> a));
            for (User u : users) {
                UserMember um = memberMap.get(u.getUserId());
                voList.add(buildUserAdminVo(u, um));
            }
        }
        return PageResult.<UserAdminVo>builder()
                .records(voList)
                .total(result.getTotalRow())
                .current(result.getPageNumber())
                .size(result.getPageSize())
                .pages(result.getTotalPage())
                .build();
    }

    private UserAdminVo buildUserAdminVo(User u, UserMember um) {
        UserAdminVo vo = UserAdminVo.builder()
                .userId(u.getUserId())
                .phone(u.getPhone())
                .username(u.getUsername())
                .nickname(u.getNickname())
                .avatar(u.getAvatar())
                .email(u.getEmail())
                .role(u.getRole())
                .status(u.getStatus())
                .lastLoginTime(u.getLastLoginTime())
                .lastLoginIp(u.getLastLoginIp())
                .createdAt(u.getCreatedAt())
                .updatedAt(u.getUpdatedAt())

                .build();
        if (um != null) {
            vo.setMemberExpireAt(um.getMemberExpireAt());
            vo.setInviteCode(um.getInviteCode());
            // 已过期视为非会员，与 MemberServiceImpl.getMemberLevel 一致
            if (um.getMemberExpireAt() != null && um.getMemberExpireAt().isBefore(LocalDateTime.now())) {
                vo.setMemberLevel(MemberLevel.NONE.getCode());
            } else {
                vo.setMemberLevel(um.getMemberLevel());
            }
        }
        return vo;
    }

    @Override
    public void updateLastLogin(String userId, String loginIp) {
        User user = User.builder()
                .userId(userId)
                .lastLoginTime(LocalDateTime.now())
                .lastLoginIp(loginIp)
                .updatedAt(LocalDateTime.now())
                .build();
        
        this.updateById(user);
        log.info("更新用户最后登录信息: userId={}, loginIp={}", userId, loginIp);
    }

    @Override
    public void banUser(String userId) {
        if (userId == null || userId.trim().isEmpty()) {
            throw new BesinessException(ErrorCode.PARAMS_ERROR, "用户ID不能为空");
        }
        User user = getById(userId);
        if (user == null) {
            throw new BesinessException(ErrorCode.NULL_ERROR, "用户不存在");
        }
        if (Integer.valueOf(0).equals(user.getStatus())) {
            throw new BesinessException(ErrorCode.PARAMS_ERROR, "该用户已被封禁");
        }
        user.setStatus(0);
        user.setUpdatedAt(LocalDateTime.now());
        updateById(user);
        log.info("管理员封禁用户: userId={}", userId);
    }

    @Override
    public void unbanUser(String userId) {
        if (userId == null || userId.trim().isEmpty()) {
            throw new BesinessException(ErrorCode.PARAMS_ERROR, "用户ID不能为空");
        }
        User user = getById(userId);
        if (user == null) {
            throw new BesinessException(ErrorCode.NULL_ERROR, "用户不存在");
        }
        if (Integer.valueOf(1).equals(user.getStatus())) {
            throw new BesinessException(ErrorCode.PARAMS_ERROR, "该用户未被封禁");
        }
        user.setStatus(1);
        user.setUpdatedAt(LocalDateTime.now());
        updateById(user);
        log.info("管理员解封用户: userId={}", userId);
    }
}
