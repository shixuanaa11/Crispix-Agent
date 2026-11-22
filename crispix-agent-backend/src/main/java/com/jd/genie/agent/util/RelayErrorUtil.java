package com.jd.genie.agent.util;

import cn.hutool.core.util.StrUtil;
import com.alibaba.fastjson.JSON;
import com.alibaba.fastjson.JSONObject;
import com.jd.genie.exception.BesinessException;
import com.jd.genie.model.response.replicate.NanoBananaProResponse;
import com.jd.genie.model.response.replicate.SeedDreamResponse;
import com.jd.genie.model.response.wavespeed.GptImage2Response;

import com.jd.genie.model.response.wavespeed.SeedVrResponse;

/**
 * 从 API 中转站响应中提取可展示的错误信息。
 */
public final class RelayErrorUtil {

    private static final int MAX_LEN = 500;

    private RelayErrorUtil() {}

    /** 从 HTTP 非 2xx 响应体提取错误（Replicate / WaveSpeed 通用） */
    public static String fromHttpBody(int statusCode, String errorBody) {
        if (StrUtil.isBlank(errorBody)) {
            return "HTTP " + statusCode;
        }
        try {
            JSONObject json = JSON.parseObject(errorBody);
            if (json.containsKey("message")) {
                return truncate(json.getString("message"));
            }
            if (json.containsKey("detail")) {
                return truncate(String.valueOf(json.get("detail")));
            }
            if (json.containsKey("error")) {
                Object err = json.get("error");
                return truncate(err instanceof String ? (String) err : JSON.toJSONString(err));
            }
            if (json.containsKey("data")) {
                JSONObject data = json.getJSONObject("data");
                if (data != null && StrUtil.isNotBlank(data.getString("error"))) {
                    return truncate(data.getString("error"));
                }
            }
        } catch (Exception ignored) {
            // 非 JSON，使用原始 body
        }
        return truncate(errorBody);
    }

    /** Replicate 通用字段提取（error / code / status） */
    public static String fromReplicateFields(String error, String code, String status) {
        if (StrUtil.isNotBlank(error)) {
            return truncate(error);
        }
        if (StrUtil.isNotBlank(code)) {
            return "code=" + code;
        }
        if ("failed".equalsIgnoreCase(status)) {
            return "status=failed";
        }
        return "未知错误";
    }

    /** Replicate NanoBanana 系列响应 */
    public static String fromReplicate(NanoBananaProResponse response) {
        if (response == null) {
            return "响应为空";
        }
        String base = fromReplicateFields(response.getError(), response.getCode(), response.getStatus());
        if (!"未知错误".equals(base)) {
            return base;
        }
        if (response.getOutput() == null || response.getOutput().trim().isEmpty()) {
            return "output 为空";
        }
        return base;
    }

    /** Replicate SeedDream 响应 */
    public static String fromReplicate(SeedDreamResponse response) {
        if (response == null) {
            return "响应为空";
        }
        if (StrUtil.isNotBlank(response.getError())) {
            return truncate(response.getError());
        }
        if (StrUtil.isNotBlank(response.getCode())) {
            return "code=" + response.getCode();
        }
        if (response.getOutput() == null || response.getOutput().isEmpty()) {
            return "output 为空";
        }
        return "未知错误";
    }

    /** WaveSpeed 通用 data.error 提取 */
    public static String fromWaveSpeed(GptImage2Response response) {
        if (response == null) {
            return "响应为空";
        }
        if (response.getData() != null && StrUtil.isNotBlank(response.getData().getError())) {
            return truncate(response.getData().getError());
        }
        if (response.getData() != null && StrUtil.isNotBlank(response.getData().getStatus())) {
            return "status=" + response.getData().getStatus();
        }
        return "code=" + response.getCode();
    }


    public static String fromWaveSpeed(SeedVrResponse response) {
        if (response == null) {
            return "响应为空";
        }
        if (response.getData() != null && StrUtil.isNotBlank(response.getData().getError())) {
            return truncate(response.getData().getError());
        }
        return "code=" + response.getCode();
    }

    /** 从异常提取中转站错误（优先 BesinessException.description） */
    public static String fromException(Throwable e) {
        if (e == null) {
            return "未知错误";
        }
        if (e instanceof BesinessException be) {
            if (StrUtil.isNotBlank(be.getDescription())) {
                return truncate(be.getDescription());
            }
            return truncate(be.getMessage());
        }
        return truncate(e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName());
    }

    private static String truncate(String s) {
        if (s == null) {
            return "";
        }
        return s.length() > MAX_LEN ? s.substring(0, MAX_LEN) + "..." : s;
    }
}
