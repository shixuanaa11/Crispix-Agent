package com.jd.genie.service;

import com.mybatisflex.core.service.IService;
import com.jd.genie.data.entity.InviteCode;
import com.jd.genie.data.vo.PageResult;
import com.jd.genie.model.req.ActivateInviteCodeReq;
import com.jd.genie.model.req.GenerateInviteCodeReq;

import java.util.List;

/**
 * 邀请码服务接口
 */
public interface InviteCodeService extends IService<InviteCode> {
    
    /**
     * 生成邀请码（管理员）
     * @param req 生成请求（包含数量、过期时间等）
     * @param adminUserId 管理员用户ID
     * @return 生成的邀请码列表
     */
    List<String> generateInviteCodes(GenerateInviteCodeReq req, String adminUserId);
    
    /**
     * 激活邀请码（用户）
     * @param req 激活请求（包含邀请码）
     * @param userId 用户ID
     * @return 激活结果
     */
    boolean activateInviteCode(ActivateInviteCodeReq req, String userId);
    
    /**
     * 查询邀请码列表（管理员）
     * @param current 当前页
     * @param size 每页大小
     * @param status 状态筛选（可选）
     * @param code 邀请码（可选，模糊）
     * @param usedByUserId 被使用用户ID（可选，模糊）
     * @return 分页结果
     */
    PageResult<InviteCode> getInviteCodeList(Long current, Long size, Integer status, String code, String usedByUserId);
    
    /**
     * 根据邀请码查询
     * @param code 邀请码
     * @return 邀请码信息
     */
    InviteCode getByCode(String code);
    
    /**
     * 验证邀请码是否有效
     * @param code 邀请码
     * @return true-有效，false-无效
     */
    boolean validateInviteCode(String code);
}
