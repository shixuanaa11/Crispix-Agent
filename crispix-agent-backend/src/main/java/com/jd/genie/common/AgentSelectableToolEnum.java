package com.jd.genie.common;

import lombok.AllArgsConstructor;
import lombok.Getter;

import java.util.Arrays;
import java.util.List;
import java.util.stream.Collectors;

/**
 * 智能体可选工具枚举（前端用于展示、后端用于校验/选择）
 */
@Getter
@AllArgsConstructor
public enum AgentSelectableToolEnum {
    GPTIMAGE2("gptimage2", "GPT-Image-2", "openAI的顶尖图像模型，当下最强的图片模型"),
    NANOBANANA2("nanobanana2", "NanoBanana 2", "Google的主流模型，图片编辑 一致性能力强"),
    SEEDDREAM("seeddream", "SeedDream 4.5", "即梦4.5，高分辨率文生图/风格化能力强，中文语境理解较好");
   

    private final String id;
    private final String name;
    private final String description;

    public static List<ToolOption> toOptions() {
        return Arrays.stream(values())
                .map(e -> new ToolOption(e.id, e.name, e.description))
                .collect(Collectors.toList());
    }

    @Getter
    @AllArgsConstructor
    public static class ToolOption {
        private final String id;
        private final String name;
        private final String description;
    }
}
