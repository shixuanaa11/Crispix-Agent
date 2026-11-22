package com.jd.genie.service.impl;

import com.alibaba.fastjson.JSON;
import com.jd.genie.common.ErrorCode;
import com.jd.genie.data.Service.PictureService;
import com.jd.genie.data.Service.ToolHistoryService;
import com.jd.genie.data.Service.UsageRecordService;
import com.jd.genie.data.entity.Picture;
import com.jd.genie.data.entity.ToolHistory;
import com.jd.genie.data.entity.UsageRecord;
import com.jd.genie.data.vo.PageResult;
import com.jd.genie.exception.BesinessException;
import com.jd.genie.manager.ReplicateManager;
import com.jd.genie.manager.WaveSpeedManager;
import com.jd.genie.model.req.replicate.*;
import com.jd.genie.model.req.wavespeed.NanoBananaProReq;
import com.jd.genie.model.req.wavespeed.SeedVrReq;
import com.jd.genie.model.response.replicate.*;
import com.jd.genie.model.response.wavespeed.NanoBananaProResponse;
import com.jd.genie.model.response.wavespeed.SeedVrResponse;
import com.jd.genie.util.ToolFileCountUtil;
import com.mybatisflex.core.paginate.Page;
import com.mybatisflex.core.query.QueryWrapper;

import com.jd.genie.model.req.ToolHistoryQueryRequest;
import com.jd.genie.model.req.UsageRecordQueryRequest;
import com.jd.genie.model.req.UsageStatisticsRequest;
import com.jd.genie.model.req.tool.SeedVr2Request;
import com.jd.genie.model.req.tool.QwenImageLayeredRequest;
import com.jd.genie.model.req.tool.RecraftCrispUpscaleRequest;
import com.jd.genie.model.req.tool.ProductRefinementRequest;
import com.jd.genie.model.req.tool.CharacterSettingSheetRequest;
import com.jd.genie.model.req.tool.FloatingIsland3DModelRequest;
import com.jd.genie.model.req.tool.ChristmasOrnament3DCharacterRequest;
import com.jd.genie.model.req.tool.CharacterToFigurineRequest;
import com.jd.genie.model.req.tool.EcommercePromotionPosterRequest;
import com.jd.genie.model.req.tool.EcommerceSceneImageRequest;
import com.jd.genie.model.req.tool.EmojiStickerRequest;
import com.jd.genie.model.req.tool.ProductDetailImageRequest;
import com.jd.genie.model.response.tool.ToolExecuteResponse;
import com.jd.genie.model.response.tool.ToolHistoryDetailResponse;
import com.jd.genie.model.response.tool.ToolStatusResponse;
import com.jd.genie.model.response.usage.UsageRecordResponse;
import com.jd.genie.model.response.usage.UsageStatisticsResponse;
import com.jd.genie.service.ToolService;
import com.jd.genie.common.ToolEnum;
import com.jd.genie.common.ToolImageResult;
import com.jd.genie.common.ToolTaskStatus;
import com.jd.genie.agent.util.ThreadUtil;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.*;
import java.util.stream.Collectors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;



import static com.jd.genie.util.ToolBoxPrompt.CHARACTER_SETTING_SHEET_PROMPT;
import static com.jd.genie.util.ToolBoxPrompt.CHARACTER_TO_FIGURINE_PROMPT;
import static com.jd.genie.util.ToolBoxPrompt.CHRISTMAS_ORNAMENT_3D_CHARACTER_PROMPT;
import static com.jd.genie.util.ToolBoxPrompt.ECOMMERCE_PROMOTION_POSTER_PROMPT;
import static com.jd.genie.util.ToolBoxPrompt.ECOMMERCE_SCENE_IMAGE_PROMPT;
import static com.jd.genie.util.ToolBoxPrompt.FLOATING_ISLAND_3D_MODEL_PROMPT;
import static com.jd.genie.util.ToolBoxPrompt.PRODUCT_DETAIL_IMAGE_PROMPT;
import static com.jd.genie.util.ToolBoxPrompt.PRODUCT_REFINEMENT_PROMPT;
import static com.jd.genie.util.ToolBoxPrompt.Q_STYLE_EMOJI_STICKER_PROMPT;

/**
 * 工具服务实现
 */
@Slf4j
@Service
public class ToolServiceImpl implements ToolService {
    
    @Autowired
    private ToolHistoryService toolHistoryService;
    
    @Autowired
    private UsageRecordService usageRecordService;
    
    @Autowired
    private ReplicateManager replicateManager;

    @Autowired
    private WaveSpeedManager waveSpeedManager;

    @Autowired
    private ReplicateExecutor replicateExecutor;
    @Autowired
    private WaveSpeedExecutor waveSpeedExecutor;
    
    @Autowired
    private PictureService pictureService;
    
    @Autowired
    private RedisTemplate<String, String> redisTemplate;
    
    // Redis缓存key前缀
    private static final String TOOL_STATUS_CACHE_PREFIX = "tool:status:";
    // 缓存过期时间（秒）- 已完成的任务缓存5分钟，处理中的任务缓存30秒
    private static final int CACHE_EXPIRE_SUCCESS = 300;  // 5分钟
    private static final int CACHE_EXPIRE_PROCESSING = 30;  // 30秒

    /**
     * 创建并保存工具历史记录与使用记录，返回两者供后续异步任务使用
     */
    private ToolRecordPair createAndSaveToolRecords(String taskId, String userId, ToolEnum toolEnum,
                                                    String inputParamsJson, int inputFileCount) {
        ToolHistory toolHistory = toolHistoryService.createProcessing(
                taskId, userId, toolEnum.getToolId(), inputParamsJson, inputFileCount);
        UsageRecord usageRecord = usageRecordService.createToolUsage(
                userId, toolHistory.getId(), toolEnum.getToolId(), toolEnum.getName(), toolEnum.getCategory());
        return new ToolRecordPair(toolHistory, usageRecord);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public ToolExecuteResponse executeRecraftCrispUpscale(RecraftCrispUpscaleRequest request, String userId) {
        String taskId = UUID.randomUUID().toString();
        ToolEnum toolEnum = ToolEnum.RECRAFT_CRISP_UPSCALE;
        Map<String, Object> inputParams = new HashMap<>();
        inputParams.put("fileId", request.getFileId());

        ToolRecordPair pair = createAndSaveToolRecords(taskId, userId, toolEnum,
                JSON.toJSONString(inputParams), ToolFileCountUtil.calculateFileCountFromRequest(request.getFileId()));
        UsageRecord usageRecord = pair.usageRecord;

        try {
            ThreadUtil.execute(() -> {
                try {
                    executeRecraftCrispUpscaleAsync(taskId, request, usageRecord.getId(), userId);
                } catch (Exception e) {
                    log.error("工具执行失败，taskId: {}", taskId, e);
                    updateToolStatus(taskId, usageRecord.getId(), ToolTaskStatus.FAILED, null, getErrorMessage(e), 0);
                }
            });
        } catch (RejectedExecutionException e) {
            log.error("线程池队列已满，无法执行工具任务，taskId: {}", taskId, e);
            updateToolStatus(taskId, usageRecord.getId(), ToolTaskStatus.FAILED, null, "系统繁忙，请稍后重试", 0);
            return ToolExecuteResponse.builder()
                    .taskId(taskId)
                    .toolId(toolEnum.getToolId())
                    .status(ToolTaskStatus.FAILED.getValue())
                    .message("系统繁忙，请稍后重试")
                    .build();
        }

        return ToolExecuteResponse.builder()
                .taskId(taskId)
                .toolId(toolEnum.getToolId())
                .status(ToolTaskStatus.PROCESSING.getValue())
                .message("工具调用已提交，正在处理中")
                .build();
    }
    
    @Override
    @Transactional(rollbackFor = Exception.class)
    public ToolExecuteResponse executeSeedVr2(SeedVr2Request request, String userId) {
        String taskId = UUID.randomUUID().toString();
        ToolEnum toolEnum = ToolEnum.SEEDVR2;
        Map<String, Object> inputParams = new HashMap<>();
        inputParams.put("fileId", request.getFileId());
        if (request.getResolution() != null) {
            inputParams.put("resolution", request.getResolution());
        }
        if (request.getOutputFormat() != null) {
            inputParams.put("outputFormat", request.getOutputFormat());
        }

        ToolRecordPair pair = createAndSaveToolRecords(taskId, userId, toolEnum,
                JSON.toJSONString(inputParams), ToolFileCountUtil.calculateFileCountFromRequest(request.getFileId()));
        UsageRecord usageRecord = pair.usageRecord;

        try {
            ThreadUtil.execute(() -> {
                try {
                    executeSeedVr2Async(taskId, request, usageRecord.getId(), userId);
                } catch (Exception e) {
                    log.error("变清晰工具执行失败，taskId: {}", taskId, e);
                    updateToolStatus(taskId, usageRecord.getId(), ToolTaskStatus.FAILED, null, getErrorMessage(e), 0);
                }
            });
        } catch (RejectedExecutionException e) {
            log.error("线程池队列已满，无法执行变清晰任务，taskId: {}", taskId, e);
            updateToolStatus(taskId, usageRecord.getId(), ToolTaskStatus.FAILED, null, "系统繁忙，请稍后重试", 0);
            return ToolExecuteResponse.builder()
                    .taskId(taskId)
                    .toolId(toolEnum.getToolId())
                    .status(ToolTaskStatus.FAILED.getValue())
                    .message("系统繁忙，请稍后重试")
                    .build();
        }

        return ToolExecuteResponse.builder()
                .taskId(taskId)
                .toolId(toolEnum.getToolId())
                .status(ToolTaskStatus.PROCESSING.getValue())
                .message("工具调用已提交，正在处理中")
                .build();
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public ToolExecuteResponse executeQwenImageLayered(QwenImageLayeredRequest request, String userId) {
        String taskId = UUID.randomUUID().toString();
        ToolEnum toolEnum = ToolEnum.QWEN_IMAGE_LAYERED;
        Map<String, Object> inputParams = new HashMap<>();
        inputParams.put("fileId", request.getFileId());
        if (request.getNumLayers() != null) {
            inputParams.put("numLayers", request.getNumLayers());
        }
        if (request.getDescription() != null) {
            inputParams.put("description", request.getDescription());
        }
        if (request.getOutputFormat() != null) {
            inputParams.put("outputFormat", request.getOutputFormat());
        }

        ToolRecordPair pair = createAndSaveToolRecords(taskId, userId, toolEnum,
                JSON.toJSONString(inputParams), ToolFileCountUtil.calculateFileCountFromRequest(request.getFileId()));
        UsageRecord usageRecord = pair.usageRecord;

        try {
            ThreadUtil.execute(() -> {
                try {
                    executeQwenImageLayeredAsync(taskId, request, usageRecord.getId(), userId);
                } catch (Exception e) {
                    log.error("工具执行失败，taskId: {}", taskId, e);
                    updateToolStatus(taskId, usageRecord.getId(), ToolTaskStatus.FAILED, null, getErrorMessage(e), 0);
                }
            });
        } catch (RejectedExecutionException e) {
            log.error("线程池队列已满，无法执行工具任务，taskId: {}", taskId, e);
            updateToolStatus(taskId, usageRecord.getId(), ToolTaskStatus.FAILED, null, "系统繁忙，请稍后重试", 0);
            return ToolExecuteResponse.builder()
                    .taskId(taskId)
                    .toolId(toolEnum.getToolId())
                    .status(ToolTaskStatus.FAILED.getValue())
                    .message("系统繁忙，请稍后重试")
                    .build();
        }
        return ToolExecuteResponse.builder()
                .taskId(taskId)
                .toolId(toolEnum.getToolId())
                .status(ToolTaskStatus.PROCESSING.getValue())
                .message("工具调用已提交，正在处理中")
                .build();
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public ToolExecuteResponse executeProductRefinement(ProductRefinementRequest request, String userId) {
        String taskId = UUID.randomUUID().toString();
        ToolEnum toolEnum = ToolEnum.PRODUCT_REFINEMENT;
        Map<String, Object> inputParams = new HashMap<>();
        inputParams.put("fileId", request.getFileId());
        if (request.getSize() != null) {
            inputParams.put("size", request.getSize());
        }
        if (request.getAspectRatio() != null) {
            inputParams.put("aspectRatio", request.getAspectRatio());
        }
        if (request.getExtraDescription() != null) {
            inputParams.put("extraDescription", request.getExtraDescription());
        }

        ToolRecordPair pair = createAndSaveToolRecords(taskId, userId, toolEnum,
                JSON.toJSONString(inputParams), ToolFileCountUtil.calculateFileCountFromRequest(request.getFileId()));
        UsageRecord usageRecord = pair.usageRecord;

        try {
            ThreadUtil.execute(() -> {
                try {
                    executeProductRefinementAsync(taskId, request, usageRecord.getId(), userId);
                } catch (Exception e) {
                    log.error("工具执行失败，taskId: {}", taskId, e);
                    updateToolStatus(taskId, usageRecord.getId(), ToolTaskStatus.FAILED, null, getErrorMessage(e), 0);
                }
            });
        } catch (RejectedExecutionException e) {
            log.error("线程池队列已满，无法执行工具任务，taskId: {}", taskId, e);
            updateToolStatus(taskId, usageRecord.getId(), ToolTaskStatus.FAILED, null, "系统繁忙，请稍后重试", 0);
            return ToolExecuteResponse.builder()
                    .taskId(taskId)
                    .toolId(toolEnum.getToolId())
                    .status(ToolTaskStatus.FAILED.getValue())
                    .message("系统繁忙，请稍后重试")
                    .build();
        }
        return ToolExecuteResponse.builder()
                .taskId(taskId)
                .toolId(toolEnum.getToolId())
                .status(ToolTaskStatus.PROCESSING.getValue())
                .message("工具调用已提交，正在处理中")
                .build();
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public ToolExecuteResponse executeCharacterSettingSheet(CharacterSettingSheetRequest request, String userId) {
        String taskId = UUID.randomUUID().toString();
        ToolEnum toolEnum = ToolEnum.CHARACTER_SETTING_SHEET;
        Map<String, Object> inputParams = new HashMap<>();
        inputParams.put("fileId", request.getFileId());
        if (request.getExtraDescription() != null) {
            inputParams.put("extraDescription", request.getExtraDescription());
        }
        if (request.getAspectRatio() != null) {
            inputParams.put("aspectRatio", request.getAspectRatio());
        }
        if (request.getOutputFormat() != null) {
            inputParams.put("outputFormat", request.getOutputFormat());
        }

        ToolRecordPair pair = createAndSaveToolRecords(taskId, userId, toolEnum,
                JSON.toJSONString(inputParams), ToolFileCountUtil.calculateFileCountFromRequest(request.getFileId()));
        UsageRecord usageRecord = pair.usageRecord;

        try {
            ThreadUtil.execute(() -> {
                try {
                    executeCharacterSettingSheetAsync(taskId, request, usageRecord.getId(), userId);
                } catch (Exception e) {
                    log.error("角色设定图工具执行失败，taskId: {}", taskId, e);
                    updateToolStatus(taskId, usageRecord.getId(), ToolTaskStatus.FAILED, null, getErrorMessage(e), 0);
                }
            });
        } catch (RejectedExecutionException e) {
            log.error("线程池队列已满，无法执行角色设定图任务，taskId: {}", taskId, e);
            updateToolStatus(taskId, usageRecord.getId(), ToolTaskStatus.FAILED, null, "系统繁忙，请稍后重试", 0);
            return ToolExecuteResponse.builder()
                    .taskId(taskId)
                    .toolId(toolEnum.getToolId())
                    .status(ToolTaskStatus.FAILED.getValue())
                    .message("系统繁忙，请稍后重试")
                    .build();
        }
        return ToolExecuteResponse.builder()
                .taskId(taskId)
                .toolId(toolEnum.getToolId())
                .status(ToolTaskStatus.PROCESSING.getValue())
                .message("工具调用已提交，正在处理中")
                .build();
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public ToolExecuteResponse executeFloatingIsland3DModel(FloatingIsland3DModelRequest request, String userId) {
        String taskId = UUID.randomUUID().toString();
        ToolEnum toolEnum = ToolEnum.FLOATING_ISLAND_3D_MODEL;
        Map<String, Object> inputParams = new HashMap<>();
        inputParams.put("location", request.getLocation());
        if (request.getFileId() != null) {
            inputParams.put("fileId", request.getFileId());
        }
        if (request.getSize() != null) {
            inputParams.put("size", request.getSize());
        }
        if (request.getAspectRatio() != null) {
            inputParams.put("aspectRatio", request.getAspectRatio());
        }
        if (request.getExtraDescription() != null) {
            inputParams.put("extraDescription", request.getExtraDescription());
        }

        ToolRecordPair pair = createAndSaveToolRecords(taskId, userId, toolEnum,
                JSON.toJSONString(inputParams), ToolFileCountUtil.calculateFileCountFromRequest(request.getFileId()));
        UsageRecord usageRecord = pair.usageRecord;

        try {
            ThreadUtil.execute(() -> {
                try {
                    executeFloatingIsland3DModelAsync(taskId, request, usageRecord.getId(), userId);
                } catch (Exception e) {
                    log.error("漂浮岛立体模型工具执行失败，taskId: {}", taskId, e);
                    updateToolStatus(taskId, usageRecord.getId(), ToolTaskStatus.FAILED, null, getErrorMessage(e), 0);
                }
            });
        } catch (RejectedExecutionException e) {
            log.error("线程池队列已满，无法执行漂浮岛立体模型任务，taskId: {}", taskId, e);
            updateToolStatus(taskId, usageRecord.getId(), ToolTaskStatus.FAILED, null, "系统繁忙，请稍后重试", 0);
            return ToolExecuteResponse.builder()
                    .taskId(taskId)
                    .toolId(toolEnum.getToolId())
                    .status(ToolTaskStatus.FAILED.getValue())
                    .message("系统繁忙，请稍后重试")
                    .build();
        }
        return ToolExecuteResponse.builder()
                .taskId(taskId)
                .toolId(toolEnum.getToolId())
                .status(ToolTaskStatus.PROCESSING.getValue())
                .message("工具调用已提交，正在处理中")
                .build();
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public ToolExecuteResponse executeChristmasOrnament3DCharacter(ChristmasOrnament3DCharacterRequest request, String userId) {
        String taskId = UUID.randomUUID().toString();
        ToolEnum toolEnum = ToolEnum.CHRISTMAS_ORNAMENT_3D_CHARACTER;
        Map<String, Object> inputParams = new HashMap<>();
        inputParams.put("fileId", request.getFileId());
        if (request.getSize() != null) {
            inputParams.put("size", request.getSize());
        }
        if (request.getAspectRatio() != null) {
            inputParams.put("aspectRatio", request.getAspectRatio());
        }
        if (request.getExtraDescription() != null) {
            inputParams.put("extraDescription", request.getExtraDescription());
        }

        ToolRecordPair pair = createAndSaveToolRecords(taskId, userId, toolEnum,
                JSON.toJSONString(inputParams), ToolFileCountUtil.calculateFileCountFromRequest(request.getFileId()));
        UsageRecord usageRecord = pair.usageRecord;

        try {
            ThreadUtil.execute(() -> {
                try {
                    executeChristmasOrnament3DCharacterAsync(taskId, request, usageRecord.getId(), userId);
                } catch (Exception e) {
                    log.error("圣诞装饰品3D人物工具执行失败，taskId: {}", taskId, e);
                    updateToolStatus(taskId, usageRecord.getId(), ToolTaskStatus.FAILED, null, getErrorMessage(e), 0);
                }
            });
        } catch (RejectedExecutionException e) {
            log.error("线程池队列已满，无法执行圣诞装饰品3D人物任务，taskId: {}", taskId, e);
            updateToolStatus(taskId, usageRecord.getId(), ToolTaskStatus.FAILED, null, "系统繁忙，请稍后重试", 0);
            return ToolExecuteResponse.builder()
                    .taskId(taskId)
                    .toolId(toolEnum.getToolId())
                    .status(ToolTaskStatus.FAILED.getValue())
                    .message("系统繁忙，请稍后重试")
                    .build();
        }
        return ToolExecuteResponse.builder()
                .taskId(taskId)
                .toolId(toolEnum.getToolId())
                .status(ToolTaskStatus.PROCESSING.getValue())
                .message("工具调用已提交，正在处理中")
                .build();
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public ToolExecuteResponse executeCharacterToFigurine(CharacterToFigurineRequest request, String userId) {
        String taskId = UUID.randomUUID().toString();
        ToolEnum toolEnum = ToolEnum.CHARACTER_TO_FIGURINE;


        ToolRecordPair pair = createAndSaveToolRecords(taskId, userId, toolEnum,
                JSON.toJSONString(request), ToolFileCountUtil.calculateFileCountFromRequest(request.getFileId()));
        UsageRecord usageRecord = pair.usageRecord;

        try {
            ThreadUtil.execute(() -> {
                try {
                    executeCharacterToFigurineAsync(taskId, request, usageRecord.getId(), userId);
                } catch (Exception e) {
                    log.error("人物转手办工具执行失败，taskId: {}", taskId, e);
                    updateToolStatus(taskId, usageRecord.getId(), ToolTaskStatus.FAILED, null, getErrorMessage(e), 0);
                }
            });
        } catch (RejectedExecutionException e) {
            log.error("线程池队列已满，无法执行人物转手办任务，taskId: {}", taskId, e);
            updateToolStatus(taskId, usageRecord.getId(), ToolTaskStatus.FAILED, null, "系统繁忙，请稍后重试", 0);
            return ToolExecuteResponse.builder()
                    .taskId(taskId)
                    .toolId(toolEnum.getToolId())
                    .status(ToolTaskStatus.FAILED.getValue())
                    .message("系统繁忙，请稍后重试")
                    .build();
        }
        return ToolExecuteResponse.builder()
                .taskId(taskId)
                .toolId(toolEnum.getToolId())
                .status(ToolTaskStatus.PROCESSING.getValue())
                .message("工具调用已提交，正在处理中")
                .build();
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public ToolExecuteResponse executeEcommercePromotionPoster(EcommercePromotionPosterRequest request, String userId) {
        String taskId = UUID.randomUUID().toString();
        ToolEnum toolEnum = ToolEnum.ECOMMERCE_PROMOTION_POSTER;
        Map<String, Object> inputParams = new HashMap<>();
        inputParams.put("fileId", request.getFileId());
        if (request.getAspectRatio() != null) {
            inputParams.put("aspectRatio", request.getAspectRatio());
        }
        if (request.getOutputFormat() != null) {
            inputParams.put("outputFormat", request.getOutputFormat());
        }
        if (request.getExtraDescription() != null) {
            inputParams.put("extraDescription", request.getExtraDescription());
        }
        ToolRecordPair pair = createAndSaveToolRecords(taskId, userId, toolEnum,
                JSON.toJSONString(inputParams), ToolFileCountUtil.calculateFileCountFromRequest(request.getFileId()));
        UsageRecord usageRecord = pair.usageRecord;
        try {
            ThreadUtil.execute(() -> {
                try {
                    executeNanoBanana2ToolAsync(taskId, request.getFileId(), ECOMMERCE_PROMOTION_POSTER_PROMPT,
                            request.getOutputFormat(), request.getAspectRatio(),
                            usageRecord.getId(), userId, toolEnum);
                } catch (Exception e) {
                    log.error("电商宣传海报工具执行失败，taskId: {}", taskId, e);
                    updateToolStatus(taskId, usageRecord.getId(), ToolTaskStatus.FAILED, null, getErrorMessage(e), 0);
                }
            });
        } catch (RejectedExecutionException e) {
            log.error("线程池队列已满，taskId: {}", taskId, e);
            updateToolStatus(taskId, usageRecord.getId(), ToolTaskStatus.FAILED, null, "系统繁忙，请稍后重试", 0);
            return buildFailedToolResponse(taskId, toolEnum);
        }
        return buildProcessingToolResponse(taskId, toolEnum);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public ToolExecuteResponse executeProductDetailImage(ProductDetailImageRequest request, String userId) {
        String taskId = UUID.randomUUID().toString();
        ToolEnum toolEnum = ToolEnum.PRODUCT_DETAIL_IMAGE;
        Map<String, Object> inputParams = new HashMap<>();
        inputParams.put("fileId", request.getFileId());
        if (request.getContent() != null) {
            inputParams.put("content", request.getContent());
        }
        if (request.getAspectRatio() != null) {
            inputParams.put("aspectRatio", request.getAspectRatio());
        }
        if (request.getOutputFormat() != null) {
            inputParams.put("outputFormat", request.getOutputFormat());
        }
        if (request.getExtraDescription() != null) {
            inputParams.put("extraDescription", request.getExtraDescription());
        }
        ToolRecordPair pair = createAndSaveToolRecords(taskId, userId, toolEnum,
                JSON.toJSONString(inputParams), ToolFileCountUtil.calculateFileCountFromRequest(request.getFileId()));
        UsageRecord usageRecord = pair.usageRecord;
        String prompt = PRODUCT_DETAIL_IMAGE_PROMPT.replace("{content}", request.getContent() != null && !request.getContent().isEmpty() ? request.getContent() : "自行搜索");
        try {
            ThreadUtil.execute(() -> {
                try {
                    executeNanoBanana2ToolAsync(taskId, request.getFileId(), prompt,
                            request.getOutputFormat(), request.getAspectRatio(),
                            usageRecord.getId(), userId, toolEnum);
                } catch (Exception e) {
                    log.error("商品详情图工具执行失败，taskId: {}", taskId, e);
                    updateToolStatus(taskId, usageRecord.getId(), ToolTaskStatus.FAILED, null, getErrorMessage(e), 0);
                }
            });
        } catch (RejectedExecutionException e) {
            log.error("线程池队列已满，taskId: {}", taskId, e);
            updateToolStatus(taskId, usageRecord.getId(), ToolTaskStatus.FAILED, null, "系统繁忙，请稍后重试", 0);
            return buildFailedToolResponse(taskId, toolEnum);
        }
        return buildProcessingToolResponse(taskId, toolEnum);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public ToolExecuteResponse executeEcommerceSceneImage(EcommerceSceneImageRequest request, String userId) {
        String taskId = UUID.randomUUID().toString();
        ToolEnum toolEnum = ToolEnum.ECOMMERCE_SCENE_IMAGE;
        Map<String, Object> inputParams = new HashMap<>();
        inputParams.put("fileId", request.getFileId());
        if (request.getAspectRatio() != null) {
            inputParams.put("aspectRatio", request.getAspectRatio());
        }
        if (request.getOutputFormat() != null) {
            inputParams.put("outputFormat", request.getOutputFormat());
        }
        if (request.getExtraDescription() != null) {
            inputParams.put("extraDescription", request.getExtraDescription());
        }
        ToolRecordPair pair = createAndSaveToolRecords(taskId, userId, toolEnum,
                JSON.toJSONString(inputParams), ToolFileCountUtil.calculateFileCountFromRequest(request.getFileId()));
        UsageRecord usageRecord = pair.usageRecord;
        try {
            ThreadUtil.execute(() -> {
                try {
                    executeNanoBanana2ToolAsync(taskId, request.getFileId(), ECOMMERCE_SCENE_IMAGE_PROMPT,
                            request.getOutputFormat(), request.getAspectRatio(),
                            usageRecord.getId(), userId, toolEnum);
                } catch (Exception e) {
                    log.error("电商场景图工具执行失败，taskId: {}", taskId, e);
                    updateToolStatus(taskId, usageRecord.getId(), ToolTaskStatus.FAILED, null, getErrorMessage(e), 0);
                }
            });
        } catch (RejectedExecutionException e) {
            log.error("线程池队列已满，taskId: {}", taskId, e);
            updateToolStatus(taskId, usageRecord.getId(), ToolTaskStatus.FAILED, null, "系统繁忙，请稍后重试", 0);
            return buildFailedToolResponse(taskId, toolEnum);
        }
        return buildProcessingToolResponse(taskId, toolEnum);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public ToolExecuteResponse executeEmojiSticker(EmojiStickerRequest request, String userId) {
        String taskId = UUID.randomUUID().toString();
        ToolEnum toolEnum = ToolEnum.EMOJI_STICKER;
        Map<String, Object> inputParams = new HashMap<>();
        inputParams.put("fileId", request.getFileId());
        if (request.getAspectRatio() != null) {
            inputParams.put("aspectRatio", request.getAspectRatio());
        }
        if (request.getOutputFormat() != null) {
            inputParams.put("outputFormat", request.getOutputFormat());
        }
        if (request.getExtraDescription() != null) {
            inputParams.put("extraDescription", request.getExtraDescription());
        }

        ToolRecordPair pair = createAndSaveToolRecords(taskId, userId, toolEnum,
                JSON.toJSONString(inputParams), ToolFileCountUtil.calculateFileCountFromRequest(request.getFileId()));
        UsageRecord usageRecord = pair.usageRecord;

        try {

            ThreadUtil.execute(() -> {
                try {
                    // 构建提示词
                    String prompt = Q_STYLE_EMOJI_STICKER_PROMPT;
                    if (request.getExtraDescription() != null && !request.getExtraDescription().trim().isEmpty()) {
                        prompt = prompt + "额外描述：" + request.getExtraDescription();
                    }
                    // 异步调用nanobanana2
                    executeNanoBanana2ToolAsync(taskId, request.getFileId(), prompt,
                            request.getOutputFormat(), request.getAspectRatio(),
                            usageRecord.getId(), userId, toolEnum);
                } catch (Exception e) {
                    log.error("一键生表情包工具执行失败，taskId: {}", taskId, e);
                    updateToolStatus(taskId, usageRecord.getId(), ToolTaskStatus.FAILED, null, getErrorMessage(e), 0);
                }
            });
        } catch (RejectedExecutionException e) {
            log.error("线程池队列已满，taskId: {}", taskId, e);
            updateToolStatus(taskId, usageRecord.getId(), ToolTaskStatus.FAILED, null, "系统繁忙，请稍后重试", 0);
            return buildFailedToolResponse(taskId, toolEnum);
        }
        return buildProcessingToolResponse(taskId, toolEnum);
    }

    private ToolExecuteResponse buildProcessingToolResponse(String taskId, ToolEnum toolEnum) {
        return ToolExecuteResponse.builder()
                .taskId(taskId)
                .toolId(toolEnum.getToolId())
                .status(ToolTaskStatus.PROCESSING.getValue())
                .message("工具调用已提交，正在处理中")
                .build();
    }

    private ToolExecuteResponse buildFailedToolResponse(String taskId, ToolEnum toolEnum) {
        return ToolExecuteResponse.builder()
                .taskId(taskId)
                .toolId(toolEnum.getToolId())
                .status(ToolTaskStatus.FAILED.getValue())
                .message("系统繁忙，请稍后重试")
                .build();
    }

    /**
     * 异步执行 NanoBanana 2 提示词类工具（WaveSpeed），委托 replicateExecutor，统一处理输出 URL 转 fileId 与状态更新
     */
    private void executeNanoBanana2ToolAsync(String taskId, String imageFileId, String prompt,
                                             String outputFormat, String aspectRatio,
                                             Long usageRecordId, String userId, ToolEnum toolEnum) {
        long startTime = System.currentTimeMillis();
        try {
            List<String> outputImageUrls = replicateExecutor.nanobanana2Execute(imageFileId, prompt, outputFormat, aspectRatio);
            String uploadPathPrefix = String.format("tool/%s", toolEnum.getToolId());
            List<String> outputFileIds = pictureService.convertImageUrlsToFileIds(outputImageUrls, userId, uploadPathPrefix);
            Map<String, Object> outputResult = new HashMap<>();
            outputResult.put("fileIds", outputFileIds);
            outputResult.put("fileCount", outputFileIds.size());
            Integer processingTime = (int) ((System.currentTimeMillis() - startTime) / 1000);
            updateToolStatus(taskId, usageRecordId, ToolTaskStatus.SUCCESS, outputResult, null, processingTime);
        } catch (Exception e) {
            Integer processingTime = (int) ((System.currentTimeMillis() - startTime) / 1000);
            updateToolStatus(taskId, usageRecordId, ToolTaskStatus.FAILED, null, getErrorMessage(e), processingTime);
            throw e;
        }
    }

    /**
     * 异步执行 Recraft Crisp Upscale 工具
     */
    private void executeRecraftCrispUpscaleAsync(String taskId, RecraftCrispUpscaleRequest request,
                                                  Long usageRecordId, String userId) {
        long startTime = System.currentTimeMillis();
        ToolEnum toolEnum = ToolEnum.RECRAFT_CRISP_UPSCALE;

        try {
            // 1. 转换工具请求类为 Replicate 请求类（同时处理 fileId 转 URL）
            RecraftCrispUpscaleReq req = convertToRecraftCrispUpscaleReq(request);

            // 2. 调用外部接口（Replicate API）
            RecraftCrispUpscaleResponse response = replicateManager.recraftCrispUpscale(req);

            // 3. 提取外部接口返回的图片URL
            List<String> outputImageUrls = new ArrayList<>();
            if (response.getOutput() != null) {
                outputImageUrls.add(response.getOutput());
            }

            // 4. 将外部图片URL转换为fileId
            String uploadPathPrefix = String.format("tool/%s", toolEnum.getToolId());
            List<String> outputFileIds = pictureService.convertImageUrlsToFileIds(
                outputImageUrls, userId, uploadPathPrefix);

            // 5. 构建输出结果（使用fileId数组）
            Map<String, Object> outputResult = new HashMap<>();
            outputResult.put("fileIds", outputFileIds);
            outputResult.put("fileCount", outputFileIds.size());

            Integer processingTime = (int) ((System.currentTimeMillis() - startTime) / 1000);

            // 6. 更新工具历史记录和使用记录（成功）
            updateToolStatus(taskId, usageRecordId, ToolTaskStatus.SUCCESS,
                           outputResult, null, processingTime);

        } catch (Exception e) {
            Integer processingTime = (int) ((System.currentTimeMillis() - startTime) / 1000);
            updateToolStatus(taskId, usageRecordId, ToolTaskStatus.FAILED,
                           null, getErrorMessage(e), processingTime);
            throw e;
        }
    }

    /**
     * 异步执行变清晰（SeedVR2）工具（底层调用 WaveSpeed SeedVR2）
     */
    private void executeSeedVr2Async(String taskId, SeedVr2Request request,
                                     Long usageRecordId, String userId) {
        long startTime = System.currentTimeMillis();
        ToolEnum toolEnum = ToolEnum.SEEDVR2;

        try {
            SeedVrReq req = buildSeedVrReqFromSeedVr2Request(request);
            SeedVrResponse response = waveSpeedManager.seedVr(req);

            List<String> outputImageUrls = new ArrayList<>();
            if (response != null && response.getData() != null && response.getData().getOutputs() != null) {
                outputImageUrls.addAll(response.getData().getOutputs());
            }

            String uploadPathPrefix = String.format("tool/%s", toolEnum.getToolId());
            List<String> outputFileIds = pictureService.convertImageUrlsToFileIds(
                    outputImageUrls, userId, uploadPathPrefix);

            Map<String, Object> outputResult = new HashMap<>();
            outputResult.put("fileIds", outputFileIds);
            outputResult.put("fileCount", outputFileIds.size());

            Integer processingTime = (int) ((System.currentTimeMillis() - startTime) / 1000);
            updateToolStatus(taskId, usageRecordId, ToolTaskStatus.SUCCESS, outputResult, null, processingTime);
        } catch (Exception e) {
            Integer processingTime = (int) ((System.currentTimeMillis() - startTime) / 1000);
            updateToolStatus(taskId, usageRecordId, ToolTaskStatus.FAILED, null, getErrorMessage(e), processingTime);
            throw e;
        }
    }

    /**
     * 变清晰工具：将 SeedVr2Request 转为 WaveSpeed SeedVrReq（image fileId 转 URL）
     */
    private SeedVrReq buildSeedVrReqFromSeedVr2Request(SeedVr2Request request) {
        String fileId = request.getFileId();
        if (fileId == null || fileId.trim().isEmpty()) {
            throw new BesinessException(ErrorCode.PARAMS_ERROR, "缺少图片");
        }
        Picture picture = pictureService.getById(fileId);
        if (picture == null || picture.getUrl() == null) {
            throw new BesinessException(ErrorCode.PARAMS_ERROR, "图片不存在: " + fileId);
        }
        SeedVrReq req = new SeedVrReq();
        req.setImage(picture.getUrl());
        req.setTarget_resolution(request.getResolution());
        req.setOutput_format(request.getOutputFormat());
        return req;
    }

    /**
     * 异步执行 Qwen Image Layered 工具
     */
    private void executeQwenImageLayeredAsync(String taskId, QwenImageLayeredRequest request,
                                             Long usageRecordId, String userId) {
        long startTime = System.currentTimeMillis();
        ToolEnum toolEnum = ToolEnum.QWEN_IMAGE_LAYERED;

        try {
            // 1. 转换工具请求类为 Replicate 请求类（同时处理 fileId 转 URL）
            QwenLayeredReq req = convertToQwenLayeredReq(request);

            // 2. 调用外部接口（Replicate API）
            QwenLayeredResponse response = replicateManager.qwenImageLayered(req);

            // 3. 提取外部接口返回的图片URL
            List<String> outputImageUrls = new ArrayList<>();
            if (response.getOutput() != null) {
                outputImageUrls.addAll(response.getOutput());
            }

            // 4. 将外部图片URL转换为fileId
            String uploadPathPrefix = String.format("tool/%s", toolEnum.getToolId());
            List<String> outputFileIds = pictureService.convertImageUrlsToFileIds(
                outputImageUrls, userId, uploadPathPrefix);

            // 5. 构建输出结果（使用fileId数组）
            Map<String, Object> outputResult = new HashMap<>();
            outputResult.put("fileIds", outputFileIds);
            outputResult.put("fileCount", outputFileIds.size());

            Integer processingTime = (int) ((System.currentTimeMillis() - startTime) / 1000);

            // 6. 更新工具历史记录和使用记录（成功）
            updateToolStatus(taskId, usageRecordId, ToolTaskStatus.SUCCESS,
                           outputResult, null, processingTime);

        } catch (Exception e) {
            Integer processingTime = (int) ((System.currentTimeMillis() - startTime) / 1000);
            updateToolStatus(taskId, usageRecordId, ToolTaskStatus.FAILED,
                           null, getErrorMessage(e), processingTime);
            throw e;
        }
    }

    /**
     * 异步执行产品精修 product_refinement 工具
     */
    private void executeProductRefinementAsync(String taskId, ProductRefinementRequest request,
                                       Long usageRecordId, String userId) {
        long startTime = System.currentTimeMillis();
        ToolEnum toolEnum = ToolEnum.PRODUCT_REFINEMENT;

        try {
            // 1. 转换工具请求类为 Replicate 请求类（同时处理 fileId 转 URL）
            SeedDreamReq req = convertToSeedDreamReq(request);

            // 2. 调用外部接口（Replicate API - 即梦4.5）
            SeedDreamResponse response = replicateManager.seedDreamImageEdited(req);

            // 3. 提取外部接口返回的图片URL(List<String>数组)
            List<String> outputImageUrls = new ArrayList<>();
            if (response.getOutput() != null) {
                outputImageUrls.addAll(response.getOutput());
            }

            // 4. 将外部图片URL转换为fileId
            String uploadPathPrefix = String.format("tool/%s", toolEnum.getToolId());
            List<String> outputFileIds = pictureService.convertImageUrlsToFileIds(
                outputImageUrls, userId, uploadPathPrefix);

            // 5. 构建输出结果（使用fileId数组）
            Map<String, Object> outputResult = new HashMap<>();
            outputResult.put("fileIds", outputFileIds);
            outputResult.put("fileCount", outputFileIds.size());

            Integer processingTime = (int) ((System.currentTimeMillis() - startTime) / 1000);

            // 6. 更新工具历史记录和使用记录（成功）
            updateToolStatus(taskId, usageRecordId, ToolTaskStatus.SUCCESS,
                           outputResult, null, processingTime);

        } catch (Exception e) {
            Integer processingTime = (int) ((System.currentTimeMillis() - startTime) / 1000);
            updateToolStatus(taskId, usageRecordId, ToolTaskStatus.FAILED,
                           null, getErrorMessage(e), processingTime);
            throw e;
        }
    }

    /**
     * 异步执行漂浮岛立体模型工具（底层调用即梦4.5）
     */
    private void executeFloatingIsland3DModelAsync(String taskId, FloatingIsland3DModelRequest request,
                                                   Long usageRecordId, String userId) {
        long startTime = System.currentTimeMillis();
        ToolEnum toolEnum = ToolEnum.FLOATING_ISLAND_3D_MODEL;

        try {
            SeedDreamReq req = buildSeedDreamReqForFloatingIsland(request);
            SeedDreamResponse response = replicateManager.seedDreamImageEdited(req);

            List<String> outputImageUrls = new ArrayList<>();
            if (response.getOutput() != null) {
                outputImageUrls.addAll(response.getOutput());
            }

            String uploadPathPrefix = String.format("tool/%s", toolEnum.getToolId());
            List<String> outputFileIds = pictureService.convertImageUrlsToFileIds(
                    outputImageUrls, userId, uploadPathPrefix);

            Map<String, Object> outputResult = new HashMap<>();
            outputResult.put("fileIds", outputFileIds);
            outputResult.put("fileCount", outputFileIds.size());

            Integer processingTime = (int) ((System.currentTimeMillis() - startTime) / 1000);
            updateToolStatus(taskId, usageRecordId, ToolTaskStatus.SUCCESS, outputResult, null, processingTime);
        } catch (Exception e) {
            Integer processingTime = (int) ((System.currentTimeMillis() - startTime) / 1000);
            updateToolStatus(taskId, usageRecordId, ToolTaskStatus.FAILED, null, getErrorMessage(e), processingTime);
            throw e;
        }
    }

    /**
     * 异步执行圣诞装饰品3D人物工具（底层调用即梦4.5）
     */
    private void executeChristmasOrnament3DCharacterAsync(String taskId, ChristmasOrnament3DCharacterRequest request,
                                                          Long usageRecordId, String userId) {
        long startTime = System.currentTimeMillis();
        ToolEnum toolEnum = ToolEnum.CHRISTMAS_ORNAMENT_3D_CHARACTER;

        try {
            SeedDreamReq req = buildSeedDreamReqForChristmasOrnament3DCharacter(request);
            SeedDreamResponse response = replicateManager.seedDreamImageEdited(req);

            List<String> outputImageUrls = new ArrayList<>();
            if (response.getOutput() != null) {
                outputImageUrls.addAll(response.getOutput());
            }

            String uploadPathPrefix = String.format("tool/%s", toolEnum.getToolId());
            List<String> outputFileIds = pictureService.convertImageUrlsToFileIds(
                    outputImageUrls, userId, uploadPathPrefix);

            Map<String, Object> outputResult = new HashMap<>();
            outputResult.put("fileIds", outputFileIds);
            outputResult.put("fileCount", outputFileIds.size());

            Integer processingTime = (int) ((System.currentTimeMillis() - startTime) / 1000);
            updateToolStatus(taskId, usageRecordId, ToolTaskStatus.SUCCESS, outputResult, null, processingTime);
        } catch (Exception e) {
            Integer processingTime = (int) ((System.currentTimeMillis() - startTime) / 1000);
            updateToolStatus(taskId, usageRecordId, ToolTaskStatus.FAILED, null, getErrorMessage(e), processingTime);
            throw e;
        }
    }

    /**
     * 异步执行人物转手办工具（按 model 选择：banana 走 nano-banana2，seedDream 走即梦4.5）
     */
    private void executeCharacterToFigurineAsync(String taskId, CharacterToFigurineRequest request,
                                                 Long usageRecordId, String userId) {
        long startTime = System.currentTimeMillis();
        ToolEnum toolEnum = ToolEnum.CHARACTER_TO_FIGURINE;

        try {
            List<String> outputImageUrls = new ArrayList<>();
            // 构建提示词
            String prompt = CHARACTER_TO_FIGURINE_PROMPT;
            if (request.getExtraDescription() != null && !request.getExtraDescription().trim().isEmpty()) {
                prompt = prompt + "额外描述：" + request.getExtraDescription();
            }
            // 判断选择模型是seedream还是banana，选择对应的模型处理
            boolean useSeedDream = request.getModel() != null
                    && "seedDream".equalsIgnoreCase(request.getModel().trim());
            if (useSeedDream) {
                SeedDreamReq req = buildSeedDreamReqForCharacterToFigurine(request);
                SeedDreamResponse response = replicateManager.seedDreamImageEdited(req);
                if (response != null && response.getOutput() != null) {
                    outputImageUrls.addAll(response.getOutput());
                }
            } else {
                List<String> nanoOutputs = replicateExecutor.nanobanana2Execute(
                        request.getFileId(),
                        prompt,
                        request.getOutputFormat(),
                        request.getAspectRatio()
                );
                if (nanoOutputs != null && !nanoOutputs.isEmpty()) {
                    outputImageUrls.addAll(nanoOutputs);
                }
            }

            String uploadPathPrefix = String.format("tool/%s", toolEnum.getToolId());
            List<String> outputFileIds = pictureService.convertImageUrlsToFileIds(
                    outputImageUrls, userId, uploadPathPrefix);

            Map<String, Object> outputResult = new HashMap<>();
            outputResult.put("fileIds", outputFileIds);
            outputResult.put("fileCount", outputFileIds.size());

            Integer processingTime = (int) ((System.currentTimeMillis() - startTime) / 1000);
            updateToolStatus(taskId, usageRecordId, ToolTaskStatus.SUCCESS, outputResult, null, processingTime);
        } catch (Exception e) {
            Integer processingTime = (int) ((System.currentTimeMillis() - startTime) / 1000);
            updateToolStatus(taskId, usageRecordId, ToolTaskStatus.FAILED, null, getErrorMessage(e), processingTime);
            throw e;
        }
    }



    /**
     * 人物转手办工具（即梦4.5）：将 CharacterToFigurineRequest 转为 SeedDreamReq（提示词使用 CHARACTER_TO_FIGURINE_PROMPT）
     */
    private SeedDreamReq buildSeedDreamReqForCharacterToFigurine(CharacterToFigurineRequest request) {
        SeedDreamReq req = new SeedDreamReq();
        SeedDreamReq.Input input = new SeedDreamReq.Input();

        String fileId = request.getFileId();
        if (fileId == null || fileId.trim().isEmpty()) {
            throw new BesinessException(ErrorCode.PARAMS_ERROR, "缺少图片");
        }
        Picture picture = pictureService.getById(fileId);
        if (picture == null || picture.getUrl() == null) {
            throw new BesinessException(ErrorCode.PARAMS_ERROR, "图片不存在: " + fileId);
        }
        List<String> imageList = new ArrayList<>();
        imageList.add(picture.getUrl());
        input.setImage_input(imageList);
        String prompt = CHARACTER_TO_FIGURINE_PROMPT;
        if (request.getExtraDescription() != null && !request.getExtraDescription().trim().isEmpty()) {
            prompt = prompt + "额外描述：" + request.getExtraDescription();
        }
        input.setPrompt(prompt);
        input.setAspect_ratio(request.getAspectRatio() != null && !request.getAspectRatio().trim().isEmpty()
                ? request.getAspectRatio() : "match_input_image");
        input.setSize(request.getSize() != null && !request.getSize().trim().isEmpty() ? request.getSize() : "2K");
        input.setSequential_image_generation("disabled");
        input.setMax_images(1);

        req.setInput(input);
        return req;
    }

    /**
     * 异步执行角色设定图工具（底层调用 Replicate nano-banana-pro），委托 ReplicateNanoBananaProExecutor
     */
    private void executeCharacterSettingSheetAsync(String taskId, CharacterSettingSheetRequest request,
                                                   Long usageRecordId, String userId) {
        long startTime = System.currentTimeMillis();
        ToolEnum toolEnum = ToolEnum.CHARACTER_SETTING_SHEET;
        String prompt = CHARACTER_SETTING_SHEET_PROMPT;
        if (request.getExtraDescription() != null && !request.getExtraDescription().trim().isEmpty()) {
            prompt = prompt + request.getExtraDescription();
        }
        try {
            List<String> outputImageUrls = replicateExecutor.nanobananaProExecute(
                    request.getFileId(),
                    prompt,
                    request.getOutputFormat(),
                    request.getAspectRatio()
            );
            String uploadPathPrefix = String.format("tool/%s", toolEnum.getToolId());
            List<String> outputFileIds = pictureService.convertImageUrlsToFileIds(
                    outputImageUrls, userId, uploadPathPrefix);
            Map<String, Object> outputResult = new HashMap<>();
            outputResult.put("fileIds", outputFileIds);
            outputResult.put("fileCount", outputFileIds.size());
            Integer processingTime = (int) ((System.currentTimeMillis() - startTime) / 1000);
            updateToolStatus(taskId, usageRecordId, ToolTaskStatus.SUCCESS, outputResult, null, processingTime);
        } catch (Exception e) {
            Integer processingTime = (int) ((System.currentTimeMillis() - startTime) / 1000);
            updateToolStatus(taskId, usageRecordId, ToolTaskStatus.FAILED, null, getErrorMessage(e), processingTime);
            throw e;
        }
    }

    /**
     * 转换工具请求类为 图像超分 RecraftCrispUpscale 请求类（同时处理 fileId 转 URL）
     * 转换url并构造请求参数
     */
    private RecraftCrispUpscaleReq convertToRecraftCrispUpscaleReq(RecraftCrispUpscaleRequest request) {
        RecraftCrispUpscaleReq req = new RecraftCrispUpscaleReq();
        RecraftCrispUpscaleReq.Input input = new RecraftCrispUpscaleReq.Input();

        // 处理 image：如果是 fileId，转换为 URL
        String fileId = request.getFileId();
        if (fileId == null || fileId.trim().isEmpty()) {
            throw new BesinessException(ErrorCode.PARAMS_ERROR, "缺少图片");
        }
        // image 应该是 fileId，查询数据库转换为 URL
        Picture picture = pictureService.getById(fileId);
        if (picture == null || picture.getUrl() == null) {
            throw new BesinessException(ErrorCode.PARAMS_ERROR, "图片不存在: " + fileId);
        }

        input.setImage(picture.getUrl());
        req.setInput(input);
        return req;
    }

    /**
     * 转换工具请求类为 qwen_image_layed 请求类（同时处理 fileId 转 URL）
     * 转换url并构造请求参数
     */
    private QwenLayeredReq convertToQwenLayeredReq(QwenImageLayeredRequest request) {
        QwenLayeredReq req = new QwenLayeredReq();
        QwenLayeredReq.Input input = new QwenLayeredReq.Input();

        // 处理 image：如果是 fileId，转换为 URL
        String fileId = request.getFileId();
        if (fileId == null || fileId.trim().isEmpty()) {
            throw new BesinessException(ErrorCode.PARAMS_ERROR, "缺少图片");
        }
        // image 应该是 fileId，查询数据库转换为 URL
        Picture picture = pictureService.getById(fileId);
        if (picture == null || picture.getUrl() == null) {
            throw new BesinessException(ErrorCode.PARAMS_ERROR, "图片不存在: " + fileId);
        }
        input.setImage(picture.getUrl());
        if (request.getNumLayers() != null) {
            input.setNum_layers(request.getNumLayers());
        }
        if (request.getDescription() != null) {
            input.setDescription(request.getDescription());
        }
        if (request.getOutputFormat() != null) {
            input.setOutput_format(request.getOutputFormat());
        }


        req.setInput(input);
        return req;
    }

    /**
     * 转换工具请求类为产品精修请求类（同时处理 fileId 转 URL，对接即梦4.5 API）
     * @param request 产品精修工具请求
     * @return 即梦4.5 API 请求对象
     */
    private SeedDreamReq convertToSeedDreamReq(ProductRefinementRequest request) {
        SeedDreamReq req = new SeedDreamReq();
        SeedDreamReq.Input input = new SeedDreamReq.Input();

        // 处理 image：如果是 fileId，转换为 URL
        String fileId = request.getFileId();
        if (fileId == null || fileId.trim().isEmpty()) {
            throw new BesinessException(ErrorCode.PARAMS_ERROR, "缺少图片");
        }
        // image 应该是 fileId，查询数据库转换为 URL
        Picture picture = pictureService.getById(fileId);
        if (picture == null || picture.getUrl() == null) {
            throw new BesinessException(ErrorCode.PARAMS_ERROR, "图片不存在: " + fileId);
        }
        // 查询出图片构造图片数组
        List<String> imageList = new ArrayList<>();
        imageList.add(picture.getUrl());

        input.setImage_input(imageList);
        
        // 构建提示词
        String prompt = PRODUCT_REFINEMENT_PROMPT;
        if (request.getExtraDescription() != null && !request.getExtraDescription().trim().isEmpty()) {
            prompt = prompt + "该产品为" + request.getExtraDescription();
        }
        input.setPrompt(prompt);
        
        // 设置其他参数
        if (request.getAspectRatio() != null) {
            input.setAspect_ratio(request.getAspectRatio());
        }
        if (request.getSize() != null) {
            input.setSize(request.getSize());
        }

        req.setInput(input);
        return req;
    }

    /**
     * 漂浮岛立体模型工具：将 FloatingIsland3DModelRequest 转为即梦4.5 请求（提示词使用 FLOATING_ISLAND_3D_MODEL_PROMPT，${location} 替换为请求中的 location）
     */
    private SeedDreamReq buildSeedDreamReqForFloatingIsland(FloatingIsland3DModelRequest request) {
        SeedDreamReq req = new SeedDreamReq();
        SeedDreamReq.Input input = new SeedDreamReq.Input();

        String location = request.getLocation();
        if (location == null || location.trim().isEmpty()) {
            throw new BesinessException(ErrorCode.PARAMS_ERROR, "缺少地点描述（location）");
        }
        String prompt = FLOATING_ISLAND_3D_MODEL_PROMPT.replace("${location}", location);
        if(request.getExtraDescription() != null && !request.getExtraDescription().trim().isEmpty()) {
            prompt = prompt + "额外描述："+ request.getExtraDescription();
        }
        input.setPrompt(prompt);
        // 构建参考图数组,如果没有不需要构建
        if(request.getFileId() != null && !request.getFileId().trim().isEmpty()) {    
            Picture picture = pictureService.getById(request.getFileId());
            if (picture != null && picture.getUrl() != null) {
                List<String> imageList = new ArrayList<>();
                imageList.add(picture.getUrl());
                input.setImage_input(imageList);
            }
        }
        input.setSize(request.getSize());
        input.setAspect_ratio(request.getAspectRatio());
        req.setInput(input);
        return req;
    }

    /**
     * 圣诞装饰品3D人物工具：将 ChristmasOrnament3DCharacterRequest 转为即梦4.5 请求（提示词使用 CHRISTMAS_ORNAMENT_3D_CHARACTER_PROMPT）
     */
    private SeedDreamReq buildSeedDreamReqForChristmasOrnament3DCharacter(ChristmasOrnament3DCharacterRequest request) {
        SeedDreamReq req = new SeedDreamReq();
        SeedDreamReq.Input input = new SeedDreamReq.Input();

        String fileId = request.getFileId();
        if (fileId == null || fileId.trim().isEmpty()) {
            throw new BesinessException(ErrorCode.PARAMS_ERROR, "缺少图片");
        }
        Picture picture = pictureService.getById(fileId);
        if (picture == null || picture.getUrl() == null) {
            throw new BesinessException(ErrorCode.PARAMS_ERROR, "图片不存在: " + fileId);
        }
        List<String> imageList = new ArrayList<>();
        imageList.add(picture.getUrl());
        input.setImage_input(imageList);
        String prompt = CHRISTMAS_ORNAMENT_3D_CHARACTER_PROMPT;
        if (request.getExtraDescription() != null && !request.getExtraDescription().trim().isEmpty()) {
            prompt = prompt + ",额外描述：" + request.getExtraDescription();
        }
        input.setPrompt(prompt);
        input.setSize(request.getSize());
        if (request.getAspectRatio() != null && !request.getAspectRatio().trim().isEmpty()) {
            input.setAspect_ratio(request.getAspectRatio());
        }

        req.setInput(input);
        return req;
    }




    /**
     * 从异常中提取可展示的失败信息，避免 null 或空串写入任务记录。
     * 优先使用 getMessage()；若为空且为 BesinessException 则用 description；否则兜底「操作失败」。
     */
    private String getErrorMessage(Exception e) {
        if (e == null) {
            return "操作失败";
        }
        String msg = e.getMessage();
        if (msg != null && !msg.isEmpty()) {
            return msg;
        }
        if (e instanceof BesinessException) {
            String desc = ((BesinessException) e).getDescription();
            if (desc != null && !desc.isEmpty()) {
                return desc;
            }
        }
        return "操作失败";
    }

    /**
     * 更新工具历史记录和使用记录状态（委托给 ToolHistoryService / UsageRecordService）
     */
    private void updateToolStatus(String taskId, Long usageRecordId, ToolTaskStatus status,
                                  Object result, String errorMessage, Integer processingTime) {
        String outputResultJson = null;
        int outputFileCount = 0;
        if (result != null) {
            @SuppressWarnings("unchecked")
            Map<String, Object> outputMap = (Map<String, Object>) result;
            outputResultJson = JSON.toJSONString(outputMap);
            @SuppressWarnings("unchecked")
            List<String> fileIds = (List<String>) outputMap.get("fileIds");
            outputFileCount = fileIds != null ? fileIds.size() : 0;
        }
        toolHistoryService.updateTaskResult(taskId, status.getCode(), outputResultJson,
                outputFileCount, processingTime, errorMessage);
        usageRecordService.updateToolResult(usageRecordId,
                status == ToolTaskStatus.SUCCESS ? 1 : 0, errorMessage, processingTime);

        String cacheKey = TOOL_STATUS_CACHE_PREFIX + taskId;
        try {
            redisTemplate.delete(cacheKey);
            log.debug("清除任务状态缓存，taskId: {}", taskId);
        } catch (Exception e) {
            log.warn("清除缓存失败，taskId: {}", taskId, e);
        }
    }

    /**
     * inputParams 中图片：单文件用 key "file"、值 { "fileId", "url" }；多文件用 key "files"、值 [ { "fileId", "url" }, ... ]。
     * 原 fileId/fileIds 等 key 不再保留，只返回 file 或 files 对象。
     */
    private Map<String, Object> convertInputParamsToFileStructure(Map<String, Object> map) {
        if (map == null || map.isEmpty()) {
            return map;
        }
        Map<String, Object> out = new HashMap<>(map);
        for (Map.Entry<String, Object> entry : map.entrySet()) {
            Object val = entry.getValue();
            if (val == null) continue;
            if (val instanceof String) {
                String s = (String) val;
                if (s.startsWith("file_")) {
                    List<Picture> pictures = pictureService.getPicturesByFileIds(Collections.singletonList(s));
                    if (!pictures.isEmpty()) {
                        Picture p = pictures.get(0);
                        Map<String, Object> file = new HashMap<>();
                        file.put("fileId", p.getId());
                        file.put("url", p.getUrl());
                        out.remove(entry.getKey());
                        out.put("file", file);
                    }
                }
            } else if (val instanceof List) {
                @SuppressWarnings("unchecked")
                List<?> list = (List<?>) val;
                List<String> fileIds = list.stream()
                        .filter(e -> e instanceof String && ((String) e).startsWith("file_"))
                        .map(e -> (String) e)
                        .collect(Collectors.toList());
                if (!fileIds.isEmpty()) {
                    List<Picture> pictures = pictureService.getPicturesByFileIds(fileIds);
                    List<Map<String, Object>> files = pictures.stream()
                            .map(p -> {
                                Map<String, Object> f = new HashMap<>();
                                f.put("fileId", p.getId());
                                f.put("url", p.getUrl());
                                return f;
                            })
                            .collect(Collectors.toList());
                    out.remove(entry.getKey());
                    out.put("files", files);
                }
            }
        }
        return out;
    }

    /**
     * 解析 output_result JSON，返回 files（List&lt;ToolImageResult&gt;）与 fileCount，供 getToolStatus / getToolHistory 复用
     */
    private OutputResultData parseOutputResultJson(String outputResultJson) {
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
                        r.setName(p.getName());
                        r.setPicSize(p.getPicSize());
                        r.setPicWidth(p.getPicWidth());
                        r.setPicHeight(p.getPicHeight());
                        r.setPicScale(p.getPicScale());
                        r.setPicFormat(p.getPicFormat());
                        r.setPicColor(p.getPicColor());
                        return r;
                    })
                    .collect(Collectors.toList());
        }
        return new OutputResultData(files, files != null ? files.size() : fileCount);
    }

    private static class OutputResultData {
        final List<ToolImageResult> files;
        final int fileCount;
        OutputResultData(List<ToolImageResult> files, int fileCount) {
            this.files = files;
            this.fileCount = fileCount;
        }
    }

    @Override
    public PageResult<ToolHistoryDetailResponse> getToolHistory(String userId, ToolHistoryQueryRequest request) {
        if (request == null) {
            request = ToolHistoryQueryRequest.builder().pageNum(1).pageSize(20).build();
        }
        long current = request.getPageNum() != null && request.getPageNum() > 0 ? request.getPageNum().longValue() : 1L;
        long size = request.getPageSize() != null && request.getPageSize() > 0 ? request.getPageSize().longValue() : 20L;
        String toolId = request.getToolId();
        LocalDateTime createTimeStart = parseDateTime(request.getCreateTimeStart());
        LocalDateTime createTimeEnd = parseDateTime(request.getCreateTimeEnd());
        return toolHistoryService.pageDetailByCondition(userId, toolId, createTimeStart, createTimeEnd, request.getStatus(), current, size);
    }

    private static LocalDateTime parseDateTime(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            return LocalDateTime.parse(value);
        } catch (Exception e) {
            return null;
        }
    }
    
    @Override
    public ToolStatusResponse getToolStatus(String taskId) {
        // 1. 先尝试从缓存获取
        String cacheKey = TOOL_STATUS_CACHE_PREFIX + taskId;
        String cachedValue = redisTemplate.opsForValue().get(cacheKey);
        if (cachedValue != null) {
            try {
                ToolStatusResponse cached = JSON.parseObject(cachedValue, ToolStatusResponse.class);
                log.debug("从缓存获取任务状态，taskId: {}", taskId);
                return cached;
            } catch (Exception e) {
                log.warn("缓存数据解析失败，taskId: {}", taskId, e);
                // 缓存数据异常，继续查询数据库
            }
        }
        
        // 2. 缓存未命中，查询数据库
        ToolHistory toolHistory = toolHistoryService.getByTaskId(taskId);
        
        if (toolHistory == null) {
            throw new BesinessException(ErrorCode.PARAMS_ERROR, "任务不存在");
        }
        
        ToolEnum toolEnum = ToolEnum.fromToolId(toolHistory.getToolId());
        
        // 输出结果：复用 parseOutputResultJson -> files + fileCount
        OutputResultData outputData = parseOutputResultJson(toolHistory.getOutputResult());
        ToolStatusResponse.ToolOutputResult outputResult = outputData != null
                ? ToolStatusResponse.ToolOutputResult.builder()
                        .files(outputData.files)
                        .fileCount(outputData.fileCount)
                        .build()
                : null;
        
        // 输入参数：单文件 { "file": { fileId, url } }，多文件 { "files": [ ... ] }
        Map<String, Object> inputParams = toolHistory.getInputParams() != null
                ? JSON.parseObject(toolHistory.getInputParams(), Map.class)
                : null;
        if (inputParams != null) {
            inputParams = convertInputParamsToFileStructure(inputParams);
        }
        
        // 将数字状态转换为字符串状态
        String statusValue = ToolTaskStatus.codeToValue(toolHistory.getStatus());
        
        ToolStatusResponse response = ToolStatusResponse.builder()
                .taskId(taskId)
                .toolId(toolHistory.getToolId())
                .toolName(toolEnum.getName())
                .status(statusValue)
                .errorMessage(toolHistory.getErrorMessage())
                .inputParams(inputParams)
                .outputResult(outputResult)
                .processingTime(toolHistory.getProcessingTime())
                .createdAt(toolHistory.getCreatedAt())
                .updatedAt(toolHistory.getUpdatedAt())
                .build();
        
        // 3. 写入缓存（根据任务状态设置不同的过期时间）
        try {
            String responseJson = JSON.toJSONString(response);
            int expireSeconds = (toolHistory.getStatus() == ToolTaskStatus.SUCCESS.getCode() || 
                                toolHistory.getStatus() == ToolTaskStatus.FAILED.getCode()) 
                                ? CACHE_EXPIRE_SUCCESS : CACHE_EXPIRE_PROCESSING;
            redisTemplate.opsForValue().set(cacheKey, responseJson, expireSeconds, TimeUnit.SECONDS);
        } catch (Exception e) {
            log.warn("写入缓存失败，taskId: {}", taskId, e);
            // 缓存写入失败不影响主流程
        }
        
        return response;
    }
    
    @Override
    public PageResult<UsageRecordResponse> getUsageRecords(UsageRecordQueryRequest request) {
        // 参数校验
        Long current = request.getPageNum() != null ? request.getPageNum().longValue() : 1L;
        Long size = request.getPageSize() != null ? request.getPageSize().longValue() : 20L;
        
        if (current < 1) {
            current = 1L;
        }
        if (size < 1) {
            size = 20L;
        }
        
        // 构建查询条件
        QueryWrapper queryWrapper = QueryWrapper.create();
        queryWrapper.eq("user_id", request.getUserId());
        
        if (request.getSourceType() != null) {
            queryWrapper.eq("source_type", request.getSourceType());
        }
        if (request.getToolId() != null && !request.getToolId().isEmpty()) {
            queryWrapper.eq("tool_id", request.getToolId());
        }
        if (request.getModelName() != null && !request.getModelName().isEmpty()) {
            queryWrapper.eq("model_name", request.getModelName());
        }
        if (request.getCategory() != null && !request.getCategory().isEmpty()) {
            queryWrapper.eq("category", request.getCategory());
        }
        if (request.getIsSuccess() != null) {
            queryWrapper.eq("is_success", request.getIsSuccess());
        }
        if (request.getStartTime() != null) {
            queryWrapper.ge("usage_time", request.getStartTime());
        }
        if (request.getEndTime() != null) {
            queryWrapper.le("usage_time", request.getEndTime());
        }
        
        queryWrapper.orderBy("usage_time", false); // 按使用时间倒序
        
        // 执行分页查询
        Page<UsageRecord> page = Page.of(current, size);
        Page<UsageRecord> result = usageRecordService.page(page, queryWrapper);
        
        // 转换为响应对象
        List<UsageRecordResponse> responseList = result.getRecords().stream()
                .map(this::convertToUsageRecordResponse)
                .collect(java.util.stream.Collectors.toList());
        
        // 构建分页结果
        return PageResult.<UsageRecordResponse>builder()
                .records(responseList)
                .total(result.getTotalRow())
                .current(result.getPageNumber())
                .size(result.getPageSize())
                .pages(result.getTotalPage())
                .build();
    }

    @Override
    public PageResult<UsageRecordResponse> getUsageRecordsForAdmin(UsageRecordQueryRequest request) {
        Long current = request.getPageNum() != null ? request.getPageNum().longValue() : 1L;
        Long size = request.getPageSize() != null ? request.getPageSize().longValue() : 20L;
        if (current < 1) current = 1L;
        if (size < 1) size = 20L;

        QueryWrapper queryWrapper = QueryWrapper.create();
        if (request.getUserId() != null && !request.getUserId().trim().isEmpty()) {
            queryWrapper.eq("user_id", request.getUserId());
        }
        if (request.getSourceType() != null) {
            queryWrapper.eq("source_type", request.getSourceType());
        }
        if (request.getToolId() != null && !request.getToolId().isEmpty()) {
            queryWrapper.eq("tool_id", request.getToolId());
        }
        if (request.getModelName() != null && !request.getModelName().isEmpty()) {
            queryWrapper.eq("model_name", request.getModelName());
        }
        if (request.getCategory() != null && !request.getCategory().isEmpty()) {
            queryWrapper.eq("category", request.getCategory());
        }
        if (request.getIsSuccess() != null) {
            queryWrapper.eq("is_success", request.getIsSuccess());
        }
        if (request.getStartTime() != null) {
            queryWrapper.ge("usage_time", request.getStartTime());
        }
        if (request.getEndTime() != null) {
            queryWrapper.le("usage_time", request.getEndTime());
        }
        queryWrapper.orderBy("usage_time", false);

        Page<UsageRecord> page = Page.of(current, size);
        Page<UsageRecord> result = usageRecordService.page(page, queryWrapper);
        List<UsageRecordResponse> responseList = result.getRecords().stream()
                .map(this::convertToUsageRecordResponse)
                .collect(java.util.stream.Collectors.toList());
        return PageResult.<UsageRecordResponse>builder()
                .records(responseList)
                .total(result.getTotalRow())
                .current(result.getPageNumber())
                .size(result.getPageSize())
                .pages(result.getTotalPage())
                .build();
    }

    /**
     * 转换为UsageRecordResponse
     */
    private UsageRecordResponse convertToUsageRecordResponse(UsageRecord record) {
        UsageRecordResponse response = UsageRecordResponse.builder()
                .userId(record.getUserId())
                .sourceType(record.getSourceType())
                .toolId(record.getToolId())
                .isSuccess(record.getIsSuccess())
                .usageTime(record.getUsageTime())
                .processingTime(record.getProcessingTime())
                .errorMessage(record.getErrorMessage())
                .createdAt(record.getCreatedAt())
                .toolHistoryId(record.getToolHistoryId())
                .build();

        if (record.getToolHistoryId() != null) {
            ToolHistory toolHistory = toolHistoryService.getById(record.getToolHistoryId());
            if (toolHistory != null) {
                response.setTaskId(toolHistory.getTaskId());
                OutputResultData outputData = parseOutputResultJson(toolHistory.getOutputResult());
                if (outputData != null) {
                    UsageRecordResponse.ToolOutputResult outputResult = UsageRecordResponse.ToolOutputResult.builder()
                            .files(outputData.files)
                            .fileCount(outputData.fileCount)
                            .build();
                    response.setOutputResult(outputResult);
                }
            }
        }

        return response;
    }
    
    @Override
    public UsageStatisticsResponse getUsageStatistics(UsageStatisticsRequest request) {
        // 构建查询条件
        QueryWrapper queryWrapper = QueryWrapper.create();
        queryWrapper.eq("user_id", request.getUserId());
        
        if (request.getSourceType() != null) {
            queryWrapper.eq("source_type", request.getSourceType());
        }
        if (request.getStartTime() != null) {
            queryWrapper.ge("usage_time", request.getStartTime());
        }
        if (request.getEndTime() != null) {
            queryWrapper.le("usage_time", request.getEndTime());
        }
        
        // 查询所有记录
        List<UsageRecord> records = usageRecordService.list(queryWrapper);
        
        // 统计
        int totalCount = records.size();
        int successCount = (int) records.stream().filter(r -> r.getIsSuccess() != null && r.getIsSuccess() == 1).count();
        int failedCount = totalCount - successCount;
        
        // 按分类统计
        Map<String, Integer> categoryCount = records.stream()
                .filter(r -> r.getCategory() != null)
                .collect(java.util.stream.Collectors.groupingBy(
                    UsageRecord::getCategory,
                    java.util.stream.Collectors.collectingAndThen(
                        java.util.stream.Collectors.counting(),
                        Long::intValue
                    )
                ));
        
        // 按模型统计
        Map<String, Integer> modelCount = records.stream()
                .filter(r -> r.getModelName() != null)
                .collect(java.util.stream.Collectors.groupingBy(
                    UsageRecord::getModelName,
                    java.util.stream.Collectors.collectingAndThen(
                        java.util.stream.Collectors.counting(),
                        Long::intValue
                    )
                ));
        
        // 每日使用情况统计
        List<UsageStatisticsResponse.DailyUsage> dailyUsage = records.stream()
                .filter(r -> r.getUsageTime() != null)
                .collect(java.util.stream.Collectors.groupingBy(
                    r -> r.getUsageTime().toLocalDate().toString(),
                    java.util.stream.Collectors.collectingAndThen(
                        java.util.stream.Collectors.toList(),
                        list -> {
                            int count = list.size();
                            int success = (int) list.stream().filter(r -> r.getIsSuccess() != null && r.getIsSuccess() == 1).count();
                            return UsageStatisticsResponse.DailyUsage.builder()
                                    .date(list.get(0).getUsageTime().toLocalDate().toString())
                                    .count(count)
                                    .successCount(success)
                                    .build();
                        }
                    )
                ))
                .values()
                .stream()
                .sorted((a, b) -> b.getDate().compareTo(a.getDate())) // 按日期倒序
                .collect(java.util.stream.Collectors.toList());
        
        return UsageStatisticsResponse.builder()
                .totalCount(totalCount)
                .successCount(successCount)
                .failedCount(failedCount)
                .categoryCount(categoryCount)
                .modelCount(modelCount)
                .dailyUsage(dailyUsage)
                .build();
    }

    /** 工具历史记录与使用记录对，用于创建记录后传递给异步任务 */
    private static class ToolRecordPair {
        final ToolHistory toolHistory;
        final UsageRecord usageRecord;

        ToolRecordPair(ToolHistory toolHistory, UsageRecord usageRecord) {
            this.toolHistory = toolHistory;
            this.usageRecord = usageRecord;
        }
    }
}

