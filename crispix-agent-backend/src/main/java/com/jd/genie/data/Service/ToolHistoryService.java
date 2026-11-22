package com.jd.genie.data.Service;

import com.mybatisflex.core.service.IService;
import com.jd.genie.data.entity.ToolHistory;
import com.jd.genie.data.vo.PageResult;
import com.jd.genie.model.response.tool.ToolHistoryDetailResponse;

import java.time.LocalDateTime;

/**
 * 工具历史记录表 服务层。
 *
 * @author axuan
 */
public interface ToolHistoryService extends IService<ToolHistory> {

    /**
     * 按用户ID和工具ID查询最近一条记录，并转换为详情响应（数据交换在数据层完成）
     */
    ToolHistoryDetailResponse getLatestDetailByUserIdAndToolId(String userId, String toolId);

    /**
     * 按用户ID和工具ID分页查询 tool_history，并转换为详情响应列表（数据交换在数据层完成）
     */
    PageResult<ToolHistoryDetailResponse> pageDetailByUserIdAndToolId(String userId, String toolId, long pageNum, long pageSize);

    /**
     * 按用户ID、工具ID及可选条件（创建时间范围、状态）分页查询，并转换为详情响应列表
     */
    PageResult<ToolHistoryDetailResponse> pageDetailByCondition(String userId, String toolId,
                                                                LocalDateTime createTimeStart, LocalDateTime createTimeEnd,
                                                                Integer status, long pageNum, long pageSize);

    /**
     * 创建处理中状态的工具历史记录
     *
     * @param taskId          任务ID
     * @param userId          用户ID
     * @param toolId          工具ID
     * @param inputParamsJson 输入参数JSON
     * @param inputFileCount  输入文件数量
     * @return 保存后的实体（含id）
     */
    ToolHistory createProcessing(String taskId, String userId, String toolId,
                                 String inputParamsJson, Integer inputFileCount);

    /**
     * 按任务ID查询工具历史记录
     */
    ToolHistory getByTaskId(String taskId);

    /**
     * 更新任务结果（状态、输出、耗时、错误信息）
     *
     * @param taskId           任务ID
     * @param status           状态码 0-处理中 1-成功 2-失败
     * @param outputResultJson 输出结果JSON，失败可为null
     * @param outputFileCount  输出文件数量
     * @param processingTime  处理耗时（秒）
     * @param errorMessage     错误信息，成功可为null
     */
    void updateTaskResult(String taskId, Integer status, String outputResultJson,
                          Integer outputFileCount, Integer processingTime, String errorMessage);
}
