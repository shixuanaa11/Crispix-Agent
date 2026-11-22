package com.jd.genie.data.Service;

import com.mybatisflex.core.service.IService;
import com.jd.genie.data.entity.UsageRecord;

/**
 * 统一使用记录表（工具和智能体） 服务层。
 *
 * @author axuan
 */
public interface UsageRecordService extends IService<UsageRecord> {

    /**
     * 创建工具调用的使用记录（处理中状态）
     *
     * @param userId        用户ID
     * @param toolHistoryId 关联的工具历史记录ID
     * @param toolId        工具ID
     * @param modelName     模型/工具名称
     * @param category      分类
     * @return 保存后的实体（含id）
     */
    UsageRecord createToolUsage(String userId, Long toolHistoryId, String toolId,
                               String modelName, String category);

    /**
     * 更新工具使用记录结果
     *
     * @param usageRecordId 使用记录ID
     * @param isSuccess     是否成功 0-失败 1-成功
     * @param errorMessage  错误信息
     * @param processingTime 处理耗时（秒）
     */
    void updateToolResult(Long usageRecordId, Integer isSuccess, String errorMessage, Integer processingTime);
}
