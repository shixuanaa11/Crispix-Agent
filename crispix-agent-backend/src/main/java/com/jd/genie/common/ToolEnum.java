package com.jd.genie.common;

import lombok.AllArgsConstructor;
import lombok.Getter;

/**
 * 工具枚举
 * 前端写死工具列表，后端通过枚举管理工具信息
 */
@Getter
@AllArgsConstructor
public enum ToolEnum {
    
    // 图像增强类
    RECRAFT_CRISP_UPSCALE("image-upscale", "图像超分增强", "图像清晰度增强工具", "enhance", "enhance-icon"),
    SEEDVR2("seedvr2", "超清增强", "比图像超分更进一步（SeedVR2）", "enhance", "enhance-icon"),
    
    // 图像处理类
    QWEN_IMAGE_LAYERED("image-layered", "图像分层", "智能图像分层工具", "process", "process-icon"),
    
    // 图像编辑类
    PRODUCT_REFINEMENT("product-refinement", "产品精修", "产品图片精修工具（对接即梦4.5）", "edit", "edit-icon"),
    CHARACTER_SETTING_SHEET("character-setting-sheet", "角色设定图", "角色设定图工具（基于 nano-banana pro）", "edit", "edit-icon"),
    FLOATING_ISLAND_3D_MODEL("floating-island-3d-model", "漂浮岛立体模型", "漂浮岛立体模型工具（对接即梦4.5）", "edit", "edit-icon"),
    CHRISTMAS_ORNAMENT_3D_CHARACTER("christmas-ornament-3d-character", "圣诞装饰品3D人物", "圣诞装饰品3D人物工具（对接即梦4.5）", "edit", "edit-icon"),
    CHARACTER_TO_FIGURINE("character-to-figurine", "人物转手办", "人物转手办工具（基于 nano-banana）", "edit", "edit-icon"),

    // NanoBanana Pro 提示词工具（WaveSpeed）
    ECOMMERCE_PROMOTION_POSTER("ecommerce-promotion-poster", "电商宣传海报", "设计产品宣传海报（nano-banana pro）", "edit", "edit-icon"),
    PRODUCT_DETAIL_IMAGE("product-detail-image", "商品详情图", "生成淘宝商品详情图（nano-banana pro）", "edit", "edit-icon"),
    ECOMMERCE_SCENE_IMAGE("ecommerce-scene-image", "电商场景图", "生成产品使用场景图（nano-banana pro）", "edit", "edit-icon"),
    EMOJI_STICKER("emoji-sticker", "一键生表情包", "Q版LINE风格表情包（nano-banana pro）", "edit", "edit-icon");
    
    /**
     * 工具ID（唯一标识）
     */
    private final String toolId;
    
    /**
     * 工具名称（显示名称）
     */
    private final String name;
    
    /**
     * 工具描述
     */
    private final String description;
    
    /**
     * 工具分类
     */
    private final String category;
    
    /**
     * 图标标识
     */
    private final String icon;
    
    /**
     * 根据工具ID获取枚举
     */
    public static ToolEnum fromToolId(String toolId) {
        for (ToolEnum tool : values()) {
            if (tool.getToolId().equals(toolId)) {
                return tool;
            }
        }
        throw new IllegalArgumentException("Unknown tool ID: " + toolId);
    }
    
    /**
     * 判断工具ID是否存在
     */
    public static boolean isValid(String toolId) {
        try {
            fromToolId(toolId);
            return true;
        } catch (IllegalArgumentException e) {
            return false;
        }
    }
}

