package com.jd.genie.agent.util;

import com.alibaba.fastjson.JSON;
import org.apache.commons.lang3.StringUtils;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 工具入参摘要裁剪工具类。
 *
 * <p>用于生成 tool_status(running) 事件中的 paramSummary，
 * 避免将大体积 Base64 图片或超长提示词直接推送到前端。
 */
public final class ToolParamSummarizer {

    private static final int MAX_STRING_LEN = 100;
    private static final int MAX_DEPTH = 2;

    private ToolParamSummarizer() {}

    /**
     * 将工具参数 JSON 字符串裁剪为摘要 Map。
     *
     * @param argumentsJson ToolCall.function.arguments（JSON 字符串）
     * @return 裁剪后的摘要 Map，解析失败返回空 Map
     */
    public static Map<String, Object> summarize(String argumentsJson) {
        if (StringUtils.isBlank(argumentsJson)) {
            return Map.of();
        }
        try {
            @SuppressWarnings("unchecked")
            Map<String, Object> raw = JSON.parseObject(argumentsJson, Map.class);
            return truncateMap(raw, 0);
        } catch (Exception e) {
            return Map.of();
        }
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> truncateMap(Map<String, Object> map, int depth) {
        Map<String, Object> result = new LinkedHashMap<>();
        for (Map.Entry<String, Object> entry : map.entrySet()) {
            result.put(entry.getKey(), truncateValue(entry.getValue(), depth));
        }
        return result;
    }

    private static Object truncateValue(Object value, int depth) {
        if (value == null) {
            return null;
        }
        if (value instanceof String str) {
            // Base64 图片数据
            if (str.startsWith("data:")) {
                return "[base64图片]";
            }
            // 保留 URL
            if (str.startsWith("http://") || str.startsWith("https://")) {
                return str;
            }
            // 截断超长字符串
            if (str.length() > MAX_STRING_LEN) {
                return str.substring(0, MAX_STRING_LEN) + "...";
            }
            return str;
        }
        if (value instanceof List<?> list) {
            return "[" + list.size() + " 项]";
        }
        if (value instanceof Map<?, ?> map && depth < MAX_DEPTH) {
            @SuppressWarnings("unchecked")
            Map<String, Object> m = (Map<String, Object>) map;
            return truncateMap(m, depth + 1);
        }
        if (value instanceof Map) {
            return "{...}";
        }
        return value;
    }
}
