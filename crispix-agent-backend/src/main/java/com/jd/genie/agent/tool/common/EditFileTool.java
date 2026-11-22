package com.jd.genie.agent.tool.common;

import com.jd.genie.agent.agent.AgentContext;
import com.jd.genie.agent.storage.StorageTemplate;
import com.jd.genie.util.SandboxPathUtils;
import com.jd.genie.agent.tool.BaseTool;
import com.jd.genie.agent.util.SpringContextHolder;
import lombok.Data;
import lombok.extern.slf4j.Slf4j;

import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;

@Slf4j
@Data
public class EditFileTool implements BaseTool {
    private AgentContext agentContext;

    @Override
    public String getName() {
        return "edit_file";
    }

    @Override
    public String getToolType() {
        return "file";
    }

    @Override
    public String getDisplayName() {
        return "文件编辑";
    }

    @Override
    public String getDescription() {
        return "在工作区文件中做精确字符串替换（相对路径）。old_string 须唯一匹配。";
    }

    @Override
    public Map<String, Object> toParams() {
        Map<String, Object> filePath = new HashMap<>();
        filePath.put("type", "string");
        filePath.put("description", "工作区内相对路径");

        Map<String, Object> oldString = new HashMap<>();
        oldString.put("type", "string");
        oldString.put("description", "要被替换的原文（须完全匹配）");

        Map<String, Object> newString = new HashMap<>();
        newString.put("type", "string");
        newString.put("description", "替换后的新文本");

        Map<String, Object> parameters = new HashMap<>();
        parameters.put("type", "object");
        Map<String, Object> properties = new HashMap<>();
        properties.put("file_path", filePath);
        properties.put("old_string", oldString);
        properties.put("new_string", newString);
        parameters.put("properties", properties);
        parameters.put("required", Arrays.asList("file_path", "old_string", "new_string"));
        return parameters;
    }

    @Override
    public Object execute(Object input) {
        try {
            Map<String, Object> params = (Map<String, Object>) input;
            String filePath = (String) params.getOrDefault("file_path", "");
            String oldString = (String) params.getOrDefault("old_string", "");
            String newString = (String) params.getOrDefault("new_string", "");
            if (filePath.isEmpty()) {
                return "edit_file 执行失败：file_path 参数不能为空";
            }
            if (oldString.isEmpty()) {
                return "edit_file 执行失败：old_string 参数不能为空";
            }
            String relative = SandboxPathUtils.normalizeRelativePath(filePath);
            StorageTemplate manager = SpringContextHolder.getApplicationContext().getBean(StorageTemplate.class);
            String result = manager.modifyFile(agentContext.getSessionId(), relative, oldString, newString);
            log.info("{} edit_file path={}", agentContext.getRequestId(), relative);
            return result;
        } catch (IllegalArgumentException e) {
            return "edit_file 参数错误: " + e.getMessage();
        } catch (Exception e) {
            log.error("{} edit_file error", agentContext.getRequestId(), e);
            return "edit_file 执行异常: " + e.getMessage();
        }
    }
}
