package com.jd.genie.data.Service.impl;

import com.jd.genie.common.ErrorCode;
import com.jd.genie.agent.memory.history.checkpoint.ConversationCheckpointService;
import com.jd.genie.data.Service.ConversationService;
import com.jd.genie.data.entity.Conversation;
import com.jd.genie.data.vo.AppListItemVo;
import com.jd.genie.data.vo.PageResult;
import com.jd.genie.exception.BesinessException;
import com.mybatisflex.core.paginate.Page;
import com.mybatisflex.core.query.QueryWrapper;
import com.mybatisflex.spring.service.impl.ServiceImpl;

import com.jd.genie.data.mapper.ConversationMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.io.Serializable;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;
import com.alibaba.fastjson.JSON;

/**
 * 用户对话会话表 服务层实现。
 *
 * @author axuan
 */
@Service
@Slf4j
public class ConversationServiceImpl extends ServiceImpl<ConversationMapper, Conversation>  implements ConversationService {

    @Autowired
    private ConversationCheckpointService checkpointService;

    /**
     * 逻辑删除 conversation 时联动物理删除 {@code conversation_checkpoint}，避免孤儿 checkpoint。
     */
    @Override
    public boolean removeById(Serializable id) {
        boolean removed = super.removeById(id);
        if (removed && id != null) {
            checkpointService.deleteByConversationId(String.valueOf(id));
        }
        return removed;
    }

    @Override
    public String createConversation(String userId, String query, List<String> fileIds, Integer deepthink, List<String> toolIds, List<String> skillIds) {
        // 构建项目id
        String conversationId = "project_" + UUID.randomUUID().toString().replace("-", "");
        // 处理附件：如果没有上传附件则存null，否则存fileId的JSON数组
        String initialImageIds = (fileIds != null && !fileIds.isEmpty())
                ? JSON.toJSONString(fileIds) 
                : null;
        String initialToolIdsJson = (toolIds != null && !toolIds.isEmpty())
                ? JSON.toJSONString(toolIds)
                : null;
        String initialSkillJson = (skillIds != null && !skillIds.isEmpty())
                ? JSON.toJSONString(skillIds)
                : null;
        Conversation conversation = Conversation.builder()
                .conversationId(conversationId)
                .initialImages(initialImageIds)
                .initialToolIds(initialToolIdsJson)
                .initialSkill(initialSkillJson)
                .initialQuery(query)
                .initialDeepthink(deepthink)
                .createdAt(LocalDateTime.now())
                .updatedAt(LocalDateTime.now())
                .userId(userId)
                .title("test")
                .build();
        boolean save = this.save(conversation);
        if (!save){
            throw new BesinessException(ErrorCode.OPERATION_ERROR,"项目数据层创建失败");
        }
        log.info("用户新建项目成功，id为：{},用户:{},问题:{},上传附件fileIds:{}",conversationId, userId, query, fileIds);
        return conversationId;
    }

    @Override
    public PageResult<AppListItemVo> getProjectsByUserId(String userId, Long current, Long size) {
        // 参数校验
        if (current == null || current < 1) {
            current = 1L;
        }
        if (size == null || size < 1) {
            size = 10L;
        }

        // 构建查询条件：按用户ID查询，按创建时间倒序
        QueryWrapper queryWrapper = QueryWrapper.create()
                .where("user_id = ?", userId)
                .orderBy("created_at", false); // 按创建时间倒序

        // 执行分页查询
        Page<Conversation> page = Page.of(current, size);
        Page<Conversation> result = this.page(page, queryWrapper);

        // 转换为VO列表
        List<AppListItemVo> voList = result.getRecords().stream()
                .map(conversation -> AppListItemVo.builder()
                        .appId(conversation.getConversationId())
                        .title(conversation.getTitle())
                        .initialQuery(conversation.getInitialQuery())
                        .createdAt(conversation.getCreatedAt())
                        .updatedAt(conversation.getUpdatedAt())
                        .userId(conversation.getUserId())
                        .build())
                .collect(Collectors.toList());

        // 构建分页结果
        return PageResult.<AppListItemVo>builder()
                .records(voList)
                .total(result.getTotalRow())
                .current(result.getPageNumber())
                .size(result.getPageSize())
                .pages(result.getTotalPage())
                .build();
    }

    @Override
    public void addLlmTokens(String conversationId, int inputDelta, int outputDelta, int totalDelta) {
        if (conversationId == null || conversationId.isEmpty()) {
            return;
        }
        if (inputDelta == 0 && outputDelta == 0 && totalDelta == 0) {
            return;
        }
        getMapper().addLlmTokens(conversationId, inputDelta, outputDelta, totalDelta, LocalDateTime.now());
    }

    @Override
    public void updateContextUsagePercent(String conversationId, double ratio) {
        if (conversationId == null || conversationId.isEmpty()) {
            return;
        }
        // ratio 是 0-1 之间的小数，乘 100 转为百分比，保留 2 位小数，上限 100
        double clamped = Math.min(ratio * 100.0, 100.0);
        BigDecimal percent = BigDecimal.valueOf(clamped).setScale(2, RoundingMode.HALF_UP);
        getMapper().updateContextUsagePercent(conversationId, percent, LocalDateTime.now());
    }
}
