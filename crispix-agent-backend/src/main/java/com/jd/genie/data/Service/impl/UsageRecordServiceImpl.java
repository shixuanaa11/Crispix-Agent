package com.jd.genie.data.Service.impl;

import com.mybatisflex.spring.service.impl.ServiceImpl;
import com.jd.genie.data.entity.UsageRecord;
import com.jd.genie.data.mapper.UsageRecordMapper;
import com.jd.genie.data.Service.UsageRecordService;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;

/**
 * 统一使用记录表（工具和智能体） 服务层实现。
 *
 * @author axuan
 */
@Service
public class UsageRecordServiceImpl extends ServiceImpl<UsageRecordMapper, UsageRecord> implements UsageRecordService {

    @Override
    public UsageRecord createToolUsage(String userId, Long toolHistoryId, String toolId,
                                       String modelName, String category) {
        UsageRecord entity = UsageRecord.builder()
                .userId(userId)
                .sourceType(0)
                .toolId(toolId)
                .toolHistoryId(toolHistoryId)
                .modelName(modelName)
                .category(category)
                .isSuccess(0)
                .usageCount(1)
                .usageTime(LocalDateTime.now())
                .createdAt(LocalDateTime.now())
                .build();
        save(entity);
        return entity;
    }

    @Override
    public void updateToolResult(Long usageRecordId, Integer isSuccess, String errorMessage, Integer processingTime) {
        UsageRecord entity = getById(usageRecordId);
        if (entity == null) {
            return;
        }
        entity.setIsSuccess(isSuccess);
        entity.setErrorMessage(errorMessage);
        entity.setProcessingTime(processingTime);
        entity.setUpdatedAt(LocalDateTime.now());
        updateById(entity);
    }
}
