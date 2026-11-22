package com.jd.genie.service;

import com.jd.genie.data.vo.PageResult;
import com.jd.genie.model.req.ToolExecuteRequest;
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

/**
 * 工具服务接口
 */
public interface ToolService {
    

    
    /**
     * 执行 Recraft Crisp Upscale 工具（图像超分增强）
     */
    ToolExecuteResponse executeRecraftCrispUpscale(RecraftCrispUpscaleRequest request, String userId);
    
    /**
     * 执行变清晰（SeedVR2）工具
     */
    ToolExecuteResponse executeSeedVr2(SeedVr2Request request, String userId);
    
    /**
     * 执行 Qwen Image Layered 工具（图像分层）
     */
    ToolExecuteResponse executeQwenImageLayered(QwenImageLayeredRequest request, String userId);
    
    /**
     * 执行产品精修工具（底层使用即梦4.5）
     */
    ToolExecuteResponse executeProductRefinement(ProductRefinementRequest request, String userId);

    /**
     * 执行角色设定图工具（底层使用 nano-banana-pro）
     */
    ToolExecuteResponse executeCharacterSettingSheet(CharacterSettingSheetRequest request, String userId);

    /**
     * 执行漂浮岛立体模型工具（底层使用即梦4.5）
     */
    ToolExecuteResponse executeFloatingIsland3DModel(FloatingIsland3DModelRequest request, String userId);

    /**
     * 执行圣诞装饰品3D人物工具（底层使用即梦4.5）
     */
    ToolExecuteResponse executeChristmasOrnament3DCharacter(ChristmasOrnament3DCharacterRequest request, String userId);

    /**
     * 执行人物转手办工具（底层使用 nano-banana）
     */
    ToolExecuteResponse executeCharacterToFigurine(CharacterToFigurineRequest request, String userId);

    /**
     * 执行电商宣传海报工具（WaveSpeed nano-banana pro）
     */
    ToolExecuteResponse executeEcommercePromotionPoster(EcommercePromotionPosterRequest request, String userId);

    /**
     * 执行商品详情图工具（WaveSpeed nano-banana pro）
     */
    ToolExecuteResponse executeProductDetailImage(ProductDetailImageRequest request, String userId);

    /**
     * 执行电商场景图工具（WaveSpeed nano-banana pro）
     */
    ToolExecuteResponse executeEcommerceSceneImage(EcommerceSceneImageRequest request, String userId);

    /**
     * 执行一键生表情包工具（WaveSpeed nano-banana pro）
     */
    ToolExecuteResponse executeEmojiSticker(EmojiStickerRequest request, String userId);

    /**
     * 根据工具ID及可选条件（创建时间范围、状态）从 tool_history 表分页查询历史记录
     */
    PageResult<ToolHistoryDetailResponse> getToolHistory(String userId, ToolHistoryQueryRequest request);

    /**
     * 查询工具执行状态
     */
    ToolStatusResponse getToolStatus(String taskId);
    
    /**
     * 查询统一使用记录
     */
    PageResult<UsageRecordResponse> getUsageRecords(UsageRecordQueryRequest request);

    /**
     * 管理员查询功能使用详情（不强制 userId，可查全部或按条件筛选）
     */
    PageResult<UsageRecordResponse> getUsageRecordsForAdmin(UsageRecordQueryRequest request);

    /**
     * 查询使用统计
     */
    UsageStatisticsResponse getUsageStatistics(UsageStatisticsRequest request);
}

