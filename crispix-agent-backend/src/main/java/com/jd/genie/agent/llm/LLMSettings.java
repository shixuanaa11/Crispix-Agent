package com.jd.genie.agent.llm;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.Map;

/**
 * LLM 配置类
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class LLMSettings {
    /**
     * 模型名称
     */
    private String model;

    /**
     * 用户可见的上下文窗口大小（如 128000 / 1000000），即前端圆环展示的"模型上限"。
     * 配置键：context_window_tokens。
     * 未配置时由 ContextWindowMeter 自动降级为 maxInputTokens。
     */
    private int contextWindowTokens;

    /**
     * 单次推理最大输出 token 数（API 请求参数 max_tokens）。
     * 配置键：max_tokens。
     */
    private int maxTokens;

    /**
     * 温度参数
     */
    private double temperature;

    /**
     * API 类型（openai 或 azure）
     */
    private String apiType;

    /**
     * API 密钥
     */
    private String apiKey;

    /**
     * API 版本（仅适用于 Azure）
     */
    private String apiVersion;

    /**
     * 基础 URL
     */
    private String baseUrl;

    /**
     * 接口 URL
     */
    private String interfaceUrl;

    /**
     * FunctionCall类型
     */
    private String functionCallType;

    /**
     * 最大输入 token 数量（= UI 展示的 modelWindow）
     */
    private int maxInputTokens;

    /**
     * 运行时安全预算系数（0~1.0）。
     * 分离窗口模型（doubao/qwen/GPT）：默认 1.0，runtimeBudget = maxInputTokens。
     * 共享窗口模型（Claude）：建议 0.65，runtimeBudget = maxInputTokens × 0.65（预留输出空间）。
     * 未配置（0）时自动降级为 1.0。
     */
    private double runtimeBudgetRatio;

    /**
     * 额外参数
     */
    private Map<String, Object> extParams;

}