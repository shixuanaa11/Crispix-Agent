package com.jd.genie.data.Service.impl;

import com.alibaba.fastjson.JSON;
import com.mybatisflex.core.paginate.Page;
import com.mybatisflex.core.query.QueryWrapper;
import com.mybatisflex.spring.service.impl.ServiceImpl;
import com.jd.genie.common.ToolImageResult;
import com.jd.genie.common.ToolTaskStatus;
import com.jd.genie.data.Service.PictureService;
import com.jd.genie.data.Service.ToolHistoryService;
import com.jd.genie.data.entity.Picture;
import com.jd.genie.data.entity.ToolHistory;
import com.jd.genie.data.mapper.ToolHistoryMapper;
import com.jd.genie.data.vo.PageResult;
import com.jd.genie.model.response.tool.ToolHistoryDetailResponse;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * 工具历史记录表 服务层实现。
 *
 * @author axuan
 */
@Service
public class ToolHistoryServiceImpl extends ServiceImpl<ToolHistoryMapper, ToolHistory> implements ToolHistoryService {

    @Autowired
    private PictureService pictureService;

    @Override
    public ToolHistory createProcessing(String taskId, String userId, String toolId,
                                        String inputParamsJson, Integer inputFileCount) {
        ToolHistory entity = ToolHistory.builder()
                .taskId(taskId)
                .userId(userId)
                .toolId(toolId)
                .status(ToolTaskStatus.PROCESSING.getCode())
                .inputParams(inputParamsJson)
                .inputFileCount(inputFileCount != null ? inputFileCount : 0)
                .isPublic(0)
                .createdAt(LocalDateTime.now())
                .build();
        save(entity);
        return entity;
    }

    @Override
    public ToolHistory getByTaskId(String taskId) {
        QueryWrapper qw = QueryWrapper.create().eq("task_id", taskId);
        return getOne(qw);
    }

    @Override
    public ToolHistoryDetailResponse getLatestDetailByUserIdAndToolId(String userId, String toolId) {
        QueryWrapper qw = QueryWrapper.create()
                .eq("user_id", userId)
                .eq("tool_id", toolId)
                .orderBy("created_at", false)
                .limit(1);
        ToolHistory one = getOne(qw);
        return one != null ? toToolHistoryDetailResponse(one) : null;
    }

    @Override
    public PageResult<ToolHistoryDetailResponse> pageDetailByUserIdAndToolId(String userId, String toolId, long pageNum, long pageSize) {
        return pageDetailByCondition(userId, toolId, null, null, null, pageNum, pageSize);
    }

    @Override
    public PageResult<ToolHistoryDetailResponse> pageDetailByCondition(String userId, String toolId,
                                                                       LocalDateTime createTimeStart, LocalDateTime createTimeEnd,
                                                                       Integer status, long pageNum, long pageSize) {
        QueryWrapper qw = QueryWrapper.create()
                .eq("user_id", userId)
                .eq("tool_id", toolId);
        if (createTimeStart != null) {
            qw.ge("created_at", createTimeStart);
        }
        if (createTimeEnd != null) {
            qw.le("created_at", createTimeEnd);
        }
        if (status != null) {
            qw.eq("status", status);
        }
        qw.orderBy("created_at", false);
        Page<ToolHistory> page = Page.of(pageNum, pageSize);
        Page<ToolHistory> result = page(page, qw);
        List<ToolHistoryDetailResponse> list = result.getRecords().stream()
                .map(this::toToolHistoryDetailResponse)
                .collect(Collectors.toList());
        return PageResult.<ToolHistoryDetailResponse>builder()
                .records(list)
                .total(result.getTotalRow())
                .current(result.getPageNumber())
                .size(result.getPageSize())
                .pages(result.getTotalPage())
                .build();
    }

    private ToolHistoryDetailResponse toToolHistoryDetailResponse(ToolHistory h) {
        Map<String, Object> inputParams = h.getInputParams() != null ? JSON.parseObject(h.getInputParams(), Map.class) : null;
        ToolHistoryDetailResponse.ToolOutputResult outputResult = buildOutputResult(h.getOutputResult());
        return ToolHistoryDetailResponse.builder()
                .userId(h.getUserId())
                .taskId(h.getTaskId())
                .toolId(h.getToolId())
                .status(ToolTaskStatus.codeToValue(h.getStatus()))
                .errorMessage(h.getErrorMessage())
                .inputParams(inputParams)
                .outputResult(outputResult)
                .processingTime(h.getProcessingTime())
                .createdAt(h.getCreatedAt())
                .build();
    }

    /**
     * 解析 output_result JSON，构建 ToolOutputResult，文件信息只包含 id 和 url
     */
    private ToolHistoryDetailResponse.ToolOutputResult buildOutputResult(String outputResultJson) {
        if (outputResultJson == null || outputResultJson.isEmpty()) {
            return null;
        }
        Map<String, Object> outputMap = JSON.parseObject(outputResultJson, Map.class);
        if (outputMap == null) {
            return null;
        }
        @SuppressWarnings("unchecked")
        List<String> fileIds = (List<String>) outputMap.get("fileIds");
        Object fileCountObj = outputMap.get("fileCount");
        int fileCount = fileCountObj instanceof Number ? ((Number) fileCountObj).intValue() : 0;
        List<ToolImageResult> files = null;
        if (fileIds != null && !fileIds.isEmpty()) {
            List<Picture> pictures = pictureService.getPicturesByFileIds(fileIds);
            files = pictures.stream()
                    .map(p -> {
                        ToolImageResult r = new ToolImageResult();
                        r.setFileId(p.getId());
                        r.setUrl(p.getUrl());
                        return r;
                    })
                    .collect(Collectors.toList());
        }
        return ToolHistoryDetailResponse.ToolOutputResult.builder()
                .files(files)
                .fileCount(files != null ? files.size() : fileCount)
                .build();
    }

    @Override
    public void updateTaskResult(String taskId, Integer status, String outputResultJson,
                                 Integer outputFileCount, Integer processingTime, String errorMessage) {
        ToolHistory entity = getByTaskId(taskId);
        if (entity == null) {
            return;
        }
        entity.setStatus(status);
        entity.setErrorMessage(errorMessage);
        entity.setOutputResult(outputResultJson);
        entity.setOutputFileCount(outputFileCount != null ? outputFileCount : 0);
        entity.setProcessingTime(processingTime);
        entity.setUpdatedAt(LocalDateTime.now());
        updateById(entity);
    }
}
