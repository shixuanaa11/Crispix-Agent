package com.jd.genie.service;

import com.jd.genie.data.vo.AppDetailVo;

/**
 * 项目详情服务：
 * 聚合 Conversation / MessageSession / ChatMessage（表 message）/ Picture 等数据，
 * 对外提供 project 页所需的一次性详情返回结构。
 */
public interface AppDetailService {

    /**
     * 获取项目详情（初始化信息 + 状态 + 历史消息）
     *
     * @param appId 项目ID（conversationId）
     * @return 详情结构
     */
    AppDetailVo getProjectDetail(String appId);
}


