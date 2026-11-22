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
public class WriteFileTool implements BaseTool {
    private AgentContext agentContext;

    @Override
    public String getName() {
        return "write_file";
    }

    @Override
    public String getToolType() {
        return "file";
    }

    @Override
    public String getDisplayName() {
        return "文件写入";
    }

    @Override
    public String getDescription() {
        return "在工作区写入或创建文件（相对路径）。已存在则覆盖。";
    }

    @Override
    public Map<String, Object> toParams() {
        Map<String, Object> filePath = new HashMap<>();
        filePath.put("type", "string");
        filePath.put("description", "相对路径，如 _system/scenes/项目.md 或 output/report.html");

        Map<String, Object> content = new HashMap<>();
        content.put("type", "string");
        content.put("description", "要写入的文件内容");

        Map<String, Object> parameters = new HashMap<>();
        parameters.put("type", "object");
        Map<String, Object> properties = new HashMap<>();
        properties.put("file_path", filePath);
        properties.put("content", content);
        parameters.put("properties", properties);
        parameters.put("required", Arrays.asList("file_path", "content"));
        return parameters;
    }

    @Override
    public Object execute(Object input) {
        try {
            Map<String, Object> params = (Map<String, Object>) input;
            String filePath = (String) params.getOrDefault("file_path", "");
            String content = (String) params.getOrDefault("content", "");
            if (filePath.isEmpty()) {
                return "write_file 执行失败：file_path 参数不能为空";
            }
            String relative = SandboxPathUtils.normalizeRelativePath(filePath);
            StorageTemplate manager = SpringContextHolder.getApplicationContext().getBean(StorageTemplate.class);
            String result = manager.writeFile(agentContext.getSessionId(), relative, content);
            log.info("{} write_file path={} len={}", agentContext.getRequestId(), relative, content.length());
            return result;
        } catch (IllegalArgumentException e) {
            return "write_file 参数错误: " + e.getMessage();
        } catch (Exception e) {
            log.error("{} write_file error", agentContext.getRequestId(), e);
            return "write_file 执行异常: " + e.getMessage();
        }
    }
}
