package com.jd.genie.model.response.wavespeed;

import lombok.Data;

import java.io.Serial;
import java.io.Serializable;
import java.util.List;

/**
 * WaveSpeed 接口统一返回格式（覆盖 completed / processing / failed 三种情况）
 * <pre>
 * 1. completed: code=200, data.status=completed, data.outputs 有值, data.timings 有值
 * 2. processing: code=200, data.status=processing, data.outputs 为空
 * 3. failed: code=200 或非 200, data.status=failed, data.error 有值
 * </pre>
 */
@Data
public class NanoBananaProResponse implements Serializable {
    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 业务码，200 表示成功
     */
    private Integer code;

    /**
     * 提示信息，如 "success"
     */
    private String message;

    /**
     * 业务数据，三种状态下字段略有差异
     */
    private Data data;

    /**
     * 是否成功：code=200 且 data 非 failed
     */
    public boolean isSuccess() {
        return Integer.valueOf(200).equals(code)
                && data != null
                && !"failed".equalsIgnoreCase(data.getStatus());
    }

    /**
     * 是否已完成且有输出（可直接取图）
     */
    public boolean isCompletedWithOutput() {
        return data != null
                && "completed".equalsIgnoreCase(data.getStatus())
                && data.getOutputs() != null
                && !data.getOutputs().isEmpty();
    }

    @lombok.Data
    public static class Data implements Serializable {
        @Serial
        private static final long serialVersionUID = 1L;

        /**
         * 预测任务 id，如 "pred_abc123"
         */
        private String id;

        /**
         * 模型标识，如 "wavespeed-ai/flux-dev"（failed 时可能无）
         */
        private String model;

        /**
         * 状态：completed / processing / failed
         */
        private String status;

        /**
         * 输出图片 URL 列表（completed 时有值，processing 为空列表，failed 时可能无或空）
         */
        private List<String> outputs;

        /**
         * 耗时信息（仅 completed 时通常有）
         */
        private Timings timings;

        /**
         * 错误信息（仅 status=failed 时有）
         */
        private String error;

        /**
         * 创建时间，如 "2024-01-01T12:00:00.000Z"
         */
        private String created_at;
    }

    @lombok.Data
    public static class Timings implements Serializable {
        @Serial
        private static final long serialVersionUID = 1L;

        /**
         * 推理耗时（毫秒）
         */
        private Integer inference;
    }
}
