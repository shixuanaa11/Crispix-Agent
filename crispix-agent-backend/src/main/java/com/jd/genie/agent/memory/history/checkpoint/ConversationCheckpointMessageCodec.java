package com.jd.genie.agent.memory.history.checkpoint;

import com.alibaba.fastjson.JSON;
import com.alibaba.fastjson.JSONArray;
import com.alibaba.fastjson.JSONObject;
import com.jd.genie.agent.dto.Message;
import com.jd.genie.agent.dto.tool.ToolCall;
import com.jd.genie.agent.enums.RoleType;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.stream.Collectors;

/**
 * {@link Message} 列表与 checkpoint JSON 互转；持久化前过滤 ephemeral 等运行时标记。
 */
@Slf4j
public final class ConversationCheckpointMessageCodec {

    private ConversationCheckpointMessageCodec() {
    }

    /**
     * 序列化为 JSON 字符串（role 统一存小写字符串，避免枚举反序列化失败）。
     */
    public static String serialize(List<Message> messages) {
        List<Message> prepared = prepareForSave(messages, Integer.MAX_VALUE);
        if (prepared.isEmpty()) {
            return "[]";
        }
        return JSON.toJSONString(toJsonArray(prepared));
    }

    /**
     * 从 JSON 反序列化；空或非法时返回空列表。
     */
    public static List<Message> deserialize(String json) {
        if (StringUtils.isBlank(json)) {
            return List.of();
        }
        try {
            JSONArray array = JSON.parseArray(json);
            if (array == null || array.isEmpty()) {
                return List.of();
            }
            List<Message> messages = new ArrayList<>();
            for (int i = 0; i < array.size(); i++) {
                JSONObject obj = array.getJSONObject(i);
                Message message = fromJsonObject(obj);
                if (message != null) {
                    messages.add(message);
                }
            }
            if (messages.isEmpty()) {
                log.warn("[Memory][Checkpoint] deserialize produced empty list from non-empty json");
            }
            return Collections.unmodifiableList(messages);
        } catch (Exception e) {
            log.warn("[Memory][Checkpoint] deserialize failed: {}", e.getMessage());
            return List.of();
        }
    }

    /**
     * 保存前：去掉 ephemeral，可选截断尾部 maxMessages 条。
     */
    public static List<Message> prepareForSave(List<Message> messages, int maxMessages) {
        if (messages == null || messages.isEmpty()) {
            return List.of();
        }
        List<Message> filtered = messages.stream()
                .filter(m -> m != null && !m.isEphemeral())
                .collect(Collectors.toCollection(ArrayList::new));
        if (filtered.isEmpty()) {
            return List.of();
        }
        int cap = Math.max(1, maxMessages);
        if (filtered.size() <= cap) {
            return filtered;
        }
        return new ArrayList<>(filtered.subList(filtered.size() - cap, filtered.size()));
    }

    private static JSONArray toJsonArray(List<Message> messages) {
        JSONArray array = new JSONArray();
        for (Message message : messages) {
            array.add(toJsonObject(message));
        }
        return array;
    }

    private static JSONObject toJsonObject(Message message) {
        JSONObject obj = new JSONObject();
        obj.put("role", message.getRole() != null ? message.getRole().getValue() : RoleType.USER.getValue());
        obj.put("content", message.getContent());
        if (message.getImageUrls() != null && !message.getImageUrls().isEmpty()) {
            obj.put("imageUrls", message.getImageUrls());
        }
        if (StringUtils.isNotBlank(message.getToolCallId())) {
            obj.put("toolCallId", message.getToolCallId());
        }
        if (message.getToolCalls() != null && !message.getToolCalls().isEmpty()) {
            obj.put("toolCalls", message.getToolCalls());
        }
        return obj;
    }

    private static Message fromJsonObject(JSONObject obj) {
        if (obj == null) {
            return null;
        }
        RoleType role = parseRole(obj.getString("role"));
        String content = obj.getString("content");
        List<String> imageUrls = null;
        if (obj.containsKey("imageUrls")) {
            imageUrls = obj.getJSONArray("imageUrls").toJavaList(String.class);
        }
        String toolCallId = obj.getString("toolCallId");
        List<ToolCall> toolCalls = null;
        if (obj.containsKey("toolCalls")) {
            toolCalls = obj.getJSONArray("toolCalls").toJavaList(ToolCall.class);
        }
        return Message.builder()
                .role(role)
                .content(content)
                .imageUrls(imageUrls)
                .toolCallId(toolCallId)
                .toolCalls(toolCalls)
                .build();
    }

    private static RoleType parseRole(String raw) {
        if (StringUtils.isBlank(raw)) {
            return RoleType.USER;
        }
        String normalized = raw.trim();
        try {
            return RoleType.fromString(normalized.toLowerCase());
        } catch (IllegalArgumentException ignored) {
            try {
                return RoleType.valueOf(normalized.toUpperCase());
            } catch (IllegalArgumentException e) {
                log.warn("[Memory][Checkpoint] unknown role={}, fallback=user", raw);
                return RoleType.USER;
            }
        }
    }
}
