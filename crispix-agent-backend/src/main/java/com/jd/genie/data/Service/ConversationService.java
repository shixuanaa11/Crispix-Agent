package com.jd.genie.data.Service;

import com.jd.genie.data.entity.Conversation;
import com.jd.genie.data.vo.AppListItemVo;
import com.jd.genie.data.vo.PageResult;
import com.mybatisflex.core.service.IService;

import java.math.BigDecimal;
import java.util.List;



/**
 * 用户对话会话表 服务层。
 *
 * @author axuan
 */
public interface ConversationService extends IService<Conversation> {

    /**
     * 创建项目方法
     * @param userId 用户ID
     * @param query 用户提问内容
     * @param fileIds 用户上传的文件id列表（可为空）
     * @param deepthink 智能体模式选择
     * @param toolIds 用户勾选的工具列表（可为空）
     * @param skillIds 用户勾选的 skill key 列表（可为空），写入 initial_skill
     */
    String createConversation(String userId, String query, List<String> fileIds, Integer deepthink, List<String> toolIds, List<String> skillIds);

    /**
     * 根据用户ID分页查询项目列表
     * @param userId 用户ID
     * @param current 当前页码（从1开始）
     * @param size 每页大小
     * @return 分页结果
     */
    PageResult<AppListItemVo> getProjectsByUserId(String userId, Long current, Long size);

    /**
     * 会话表累计 LLM token（原子 UPDATE），用于整段消息执行完成后把本段用量并入项目会话。
     */
    void addLlmTokens(String conversationId, int inputDelta, int outputDelta, int totalDelta);

    /**
     * 更新上下文占用百分比快照（0-100）。
     * 由 context_usage SSE 事件触发，供列表页/重进页展示；实时 UI 仍以 SSE 为准。
     *
     * @param conversationId 对话 ID
     * @param ratio          context ratio（0.0-1.0），转换为百分比写入
     */
    void updateContextUsagePercent(String conversationId, double ratio);

}

