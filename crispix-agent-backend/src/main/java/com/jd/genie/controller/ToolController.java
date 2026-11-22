package com.jd.genie.controller;

import com.jd.genie.annotation.RateLimit;
import com.jd.genie.annotation.RequireMember;
import com.jd.genie.common.BaseResponse;
import com.jd.genie.common.ErrorCode;
import com.jd.genie.common.ResultUtils;
import com.jd.genie.data.vo.PageResult;
import com.jd.genie.exception.BesinessException;
import com.jd.genie.model.req.ToolExecuteRequest;
import com.jd.genie.model.req.ToolHistoryQueryRequest;
import com.jd.genie.model.req.UsageRecordQueryRequest;
import com.jd.genie.model.req.UsageStatisticsRequest;
import com.jd.genie.model.req.tool.*;

import com.jd.genie.model.response.tool.ToolExecuteResponse;
import com.jd.genie.model.response.tool.ToolHistoryDetailResponse;
import com.jd.genie.model.response.tool.ToolStatusResponse;
import com.jd.genie.model.response.usage.UsageRecordResponse;
import com.jd.genie.model.response.usage.UsageStatisticsResponse;
import com.jd.genie.service.ToolService;
import jakarta.servlet.http.HttpServletRequest;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.*;

/**
 * 工具控制器
 */
@Slf4j
@RestController
@RequestMapping("/tool")
public class ToolController {
    
    @Autowired
    private ToolService toolService;
    

    
    /**
     * 执行 Recraft Crisp Upscale 工具（图像超分增强）
     * POST /tool/recraft-crisp-upscale
     * 
     * 注意：此接口用于测试，暂时不校验登录，使用固定用户ID
     */
    @PostMapping("/recraft-crisp-upscale")
    @RequireMember(name = "图像超分")
    @RateLimit(limit = 20, window = 60, keyType = RateLimit.LimitKeyType.USER, message = "工具调用过于频繁，请稍后再试")
    public BaseResponse<ToolExecuteResponse> executeRecraftCrispUpscale(
            @RequestBody RecraftCrispUpscaleRequest request,
            HttpServletRequest httpRequest) {
        // 获取当前登录用户ID
        String userId = (String) httpRequest.getAttribute("userId");
        if (userId == null || userId.isEmpty()) {
            throw new BesinessException(ErrorCode.NO_LOGIN, "请先登录");
        }
        
        ToolExecuteResponse response = toolService.executeRecraftCrispUpscale(request, userId);
        return ResultUtils.success(response);
    }
    
    /**
     * 执行超清增强（SeedVR2）工具
     * POST /tool/seedvr2
     */
    @PostMapping("/seedvr2")
    @RequireMember(name = "超清增强工具")
    @RateLimit(limit = 20, window = 60, keyType = RateLimit.LimitKeyType.USER, message = "工具调用过于频繁，请稍后再试")
    public BaseResponse<ToolExecuteResponse> executeSeedVr2(
            @RequestBody SeedVr2Request request,
            HttpServletRequest httpRequest) {
        String userId = (String) httpRequest.getAttribute("userId");
        if (userId == null || userId.isEmpty()) {
            throw new BesinessException(ErrorCode.NO_LOGIN, "请先登录");
        }
        ToolExecuteResponse response = toolService.executeSeedVr2(request, userId);
        return ResultUtils.success(response);
    }
    
    /**
     * 执行 Qwen Image Layered 工具（图像分层）
     * POST /tool/qwen-image-layered
     */
    @PostMapping("/qwen-image-layered")
    @RequireMember(name = "图像分层工具")
    @RateLimit(limit = 20, window = 60, keyType = RateLimit.LimitKeyType.USER, message = "工具调用过于频繁，请稍后再试")
    public BaseResponse<ToolExecuteResponse> executeQwenImageLayered(
            @RequestBody QwenImageLayeredRequest request,
            HttpServletRequest httpRequest) {
        // 获取当前登录用户ID
        String userId = (String) httpRequest.getAttribute("userId");
        if (userId == null || userId.isEmpty()) {
            throw new BesinessException(ErrorCode.NO_LOGIN, "请先登录");
        }
        ToolExecuteResponse response = toolService.executeQwenImageLayered(request, userId);
        return ResultUtils.success(response);
    }
    
    /**
     * 执行产品精修工具
     * POST /tool/product-refinement
     */
    @PostMapping("/product-refinement")
    @RequireMember(name = "产品精修工具")
    @RateLimit(limit = 20, window = 60, keyType = RateLimit.LimitKeyType.USER, message = "工具调用过于频繁，请稍后再试")
    public BaseResponse<ToolExecuteResponse> executeProductRefinement(
            @RequestBody ProductRefinementRequest request,
            HttpServletRequest httpRequest) {
        // 获取当前登录用户ID
        String userId = (String) httpRequest.getAttribute("userId");
        if (userId == null || userId.isEmpty()) {
            throw new BesinessException(ErrorCode.NO_LOGIN, "请先登录");
        }
        
        ToolExecuteResponse response = toolService.executeProductRefinement(request, userId);
        return ResultUtils.success(response);
    }

    /**
     * 执行角色设定图工具
     * POST /tool/character-setting-sheet
     */
    @PostMapping("/character-setting-sheet")
    @RequireMember(name = "角色设定图工具")
    @RateLimit(limit = 20, window = 60, keyType = RateLimit.LimitKeyType.USER, message = "工具调用过于频繁，请稍后再试")
    public BaseResponse<ToolExecuteResponse> executeCharacterSettingSheet(
            @RequestBody CharacterSettingSheetRequest request,
            HttpServletRequest httpRequest) {
        String userId = (String) httpRequest.getAttribute("userId");
        if (userId == null || userId.isEmpty()) {
            throw new BesinessException(ErrorCode.NO_LOGIN, "请先登录");
        }
        ToolExecuteResponse response = toolService.executeCharacterSettingSheet(request, userId);
        return ResultUtils.success(response);
    }

    /**
     * 执行漂浮岛立体模型工具
     * POST /tool/floating-island-3d-model
     */
    @PostMapping("/floating-island-3d-model")
    @RequireMember(name = "漂浮岛立体模型工具")
    @RateLimit(limit = 20, window = 60, keyType = RateLimit.LimitKeyType.USER, message = "工具调用过于频繁，请稍后再试")
    public BaseResponse<ToolExecuteResponse> executeFloatingIsland3DModel(
            @RequestBody FloatingIsland3DModelRequest request,
            HttpServletRequest httpRequest) {
        String userId = (String) httpRequest.getAttribute("userId");
        if (userId == null || userId.isEmpty()) {
            throw new BesinessException(ErrorCode.NO_LOGIN, "请先登录");
        }
        ToolExecuteResponse response = toolService.executeFloatingIsland3DModel(request, userId);
        return ResultUtils.success(response);
    }

    /**
     * 执行圣诞装饰品3D人物工具
     * POST /tool/christmas-ornament-3d-character
     */
    @PostMapping("/christmas-ornament-3d-character")
    @RequireMember(name = "圣诞装饰品3D人物工具")
    @RateLimit(limit = 20, window = 60, keyType = RateLimit.LimitKeyType.USER, message = "工具调用过于频繁，请稍后再试")
    public BaseResponse<ToolExecuteResponse> executeChristmasOrnament3DCharacter(
            @RequestBody ChristmasOrnament3DCharacterRequest request,
            HttpServletRequest httpRequest) {
        String userId = (String) httpRequest.getAttribute("userId");
        if (userId == null || userId.isEmpty()) {
            throw new BesinessException(ErrorCode.NO_LOGIN, "请先登录");
        }
        ToolExecuteResponse response = toolService.executeChristmasOrnament3DCharacter(request, userId);
        return ResultUtils.success(response);
    }

    /**
     * 执行人物转手办工具
     * POST /tool/character-to-figurine
     */
    @PostMapping("/character-to-figurine")
    @RequireMember(name = "人物转手办工具")
    @RateLimit(limit = 20, window = 60, keyType = RateLimit.LimitKeyType.USER, message = "工具调用过于频繁，请稍后再试")
    public BaseResponse<ToolExecuteResponse> executeCharacterToFigurine(
            @RequestBody CharacterToFigurineRequest request,
            HttpServletRequest httpRequest) {
        String userId = (String) httpRequest.getAttribute("userId");
        if (userId == null || userId.isEmpty()) {
            throw new BesinessException(ErrorCode.NO_LOGIN, "请先登录");
        }
        ToolExecuteResponse response = toolService.executeCharacterToFigurine(request, userId);
        return ResultUtils.success(response);
    }

    /**
     * 执行电商宣传海报工具（nano-banana pro）
     * POST /tool/ecommerce-promotion-poster
     */
    @PostMapping("/ecommerce-promotion-poster")
    @RequireMember(name = "电商宣传海报")
    @RateLimit(limit = 20, window = 60, keyType = RateLimit.LimitKeyType.USER, message = "工具调用过于频繁，请稍后再试")
    public BaseResponse<ToolExecuteResponse> executeEcommercePromotionPoster(
            @RequestBody EcommercePromotionPosterRequest request,
            HttpServletRequest httpRequest) {
        String userId = (String) httpRequest.getAttribute("userId");
        if (userId == null || userId.isEmpty()) {
            throw new BesinessException(ErrorCode.NO_LOGIN, "请先登录");
        }
        return ResultUtils.success(toolService.executeEcommercePromotionPoster(request, userId));
    }

    /**
     * 执行商品详情图工具（nano-banana pro）
     * POST /tool/product-detail-image
     */
    @PostMapping("/product-detail-image")
    @RequireMember(name = "商品详情图")
    @RateLimit(limit = 20, window = 60, keyType = RateLimit.LimitKeyType.USER, message = "工具调用过于频繁，请稍后再试")
    public BaseResponse<ToolExecuteResponse> executeProductDetailImage(
            @RequestBody ProductDetailImageRequest request,
            HttpServletRequest httpRequest) {
        String userId = (String) httpRequest.getAttribute("userId");
        if (userId == null || userId.isEmpty()) {
            throw new BesinessException(ErrorCode.NO_LOGIN, "请先登录");
        }
        return ResultUtils.success(toolService.executeProductDetailImage(request, userId));
    }

    /**
     * 执行电商场景图工具（nano-banana pro）
     * POST /tool/ecommerce-scene-image
     */
    @PostMapping("/ecommerce-scene-image")
    @RequireMember(name = "电商场景图")
    @RateLimit(limit = 20, window = 60, keyType = RateLimit.LimitKeyType.USER, message = "工具调用过于频繁，请稍后再试")
    public BaseResponse<ToolExecuteResponse> executeEcommerceSceneImage(
            @RequestBody EcommerceSceneImageRequest request,
            HttpServletRequest httpRequest) {
        String userId = (String) httpRequest.getAttribute("userId");
        if (userId == null || userId.isEmpty()) {
            throw new BesinessException(ErrorCode.NO_LOGIN, "请先登录");
        }
        return ResultUtils.success(toolService.executeEcommerceSceneImage(request, userId));
    }

    /**
     * 执行一键生表情包工具（nano-banana pro）
     * POST /tool/emoji-sticker
     */
    @PostMapping("/emoji-sticker")
    @RequireMember(name = "一键生表情包")
    @RateLimit(limit = 20, window = 60, keyType = RateLimit.LimitKeyType.USER, message = "工具调用过于频繁，请稍后再试")
    public BaseResponse<ToolExecuteResponse> executeEmojiSticker(
            @RequestBody EmojiStickerRequest request,
            HttpServletRequest httpRequest) {
        String userId = (String) httpRequest.getAttribute("userId");
        if (userId == null || userId.isEmpty()) {
            throw new BesinessException(ErrorCode.NO_LOGIN, "请先登录");
        }
        return ResultUtils.success(toolService.executeEmojiSticker(request, userId));
    }

    /**
     * 根据工具ID从 tool_history 表分页查询该工具的历史记录，支持按创建时间范围、状态筛选
     * GET /tool/{toolId}/history?pageNum=1&pageSize=20&createTimeStart=xxx&createTimeEnd=xxx&status=0|1|2
     */
    @GetMapping("/history")
    public BaseResponse<PageResult<ToolHistoryDetailResponse>> getToolHistory(

            @RequestParam(defaultValue = "1") Integer pageNum,
            @RequestParam(defaultValue = "20") Integer pageSize,
            @RequestParam(required = false)  String toolId,
            @RequestParam(required = false) String createTimeStart,
            @RequestParam(required = false) String createTimeEnd,
            @RequestParam(required = false) Integer status,
            HttpServletRequest httpRequest) {
        String userId = (String) httpRequest.getAttribute("userId");
        if (userId == null || userId.isEmpty()) {
            throw new BesinessException(ErrorCode.NO_LOGIN, "请先登录");
        }
        ToolHistoryQueryRequest request = ToolHistoryQueryRequest.builder()
                .toolId(toolId)
                .pageNum(pageNum)
                .pageSize(pageSize)
                .createTimeStart(createTimeStart)
                .createTimeEnd(createTimeEnd)
                .status(status)
                .build();
        PageResult<ToolHistoryDetailResponse> result = toolService.getToolHistory(userId, request);
        return ResultUtils.success(result);
    }
    
    /**
     * 查询工具执行状态
     * GET /tool/status/{taskId}
     */
    @GetMapping("/status/{taskId}")
    @RateLimit(limit = 100, window = 60, keyType = RateLimit.LimitKeyType.IP, message = "查询过于频繁，请稍后再试")
    public BaseResponse<ToolStatusResponse> getToolStatus(@PathVariable String taskId) {
        ToolStatusResponse response = toolService.getToolStatus(taskId);
        return ResultUtils.success(response);
    }
    
    /**
     * 查询统一使用记录（支持按工具ID筛选，便于工具详情页获取该工具的历史记录）
     * GET /tool/usage/records
     * 可选参数：toolId-工具ID，pageNum-页码，pageSize-每页条数 等
     */
    @GetMapping("/usage/records")
    public BaseResponse<PageResult<UsageRecordResponse>> getUsageRecords(
            UsageRecordQueryRequest request,
            HttpServletRequest httpRequest) {
        // 获取当前登录用户ID
        String userId = (String) httpRequest.getAttribute("userId");
        if (userId == null || userId.isEmpty()) {
            throw new BesinessException(ErrorCode.NO_LOGIN, "请先登录");
        }
        
        // 设置用户ID
        request.setUserId(userId);
        
        PageResult<UsageRecordResponse> result = toolService.getUsageRecords(request);
        return ResultUtils.success(result);
    }
    
    /**
     * 查询使用统计
     * GET /tool/usage/statistics
     */
    @GetMapping("/usage/statistics")
    public BaseResponse<UsageStatisticsResponse> getUsageStatistics(
            UsageStatisticsRequest request,
            HttpServletRequest httpRequest) {
        // 获取当前登录用户ID
        String userId = (String) httpRequest.getAttribute("userId");
        if (userId == null || userId.isEmpty()) {
            throw new BesinessException(ErrorCode.NO_LOGIN, "请先登录");
        }
        
        // 设置用户ID
        request.setUserId(userId);
        
        UsageStatisticsResponse response = toolService.getUsageStatistics(request);
        return ResultUtils.success(response);
    }
}

