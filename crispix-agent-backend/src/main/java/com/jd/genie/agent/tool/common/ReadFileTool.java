package com.jd.genie.agent.tool.common;

import com.jd.genie.agent.agent.AgentContext;
import com.jd.genie.agent.storage.StorageTemplate;
import com.jd.genie.util.SandboxPathUtils;
import com.jd.genie.agent.tool.BaseTool;
import com.jd.genie.agent.util.SpringContextHolder;
import lombok.Data;
import lombok.extern.slf4j.Slf4j;

import java.util.Collections;
import java.util.HashMap;
import java.util.Map;

@Slf4j
@Data
public class ReadFileTool implements BaseTool {
    private AgentContext agentContext;

    @Override
    public String getName() {
        return "read_file";
    }

    @Override
    public String getToolType() {
        return "file";
    }

    @Override
    public String getDisplayName() {
        return "文件读取";
    }

    @Override
    public String getDescription() {
        return "读取工作区中指定文本文件的相对路径内容。支持 .txt、.md、.py、.json、.csv、.html 等。"
                + "路径为相对路径，如 _system/scenes/项目.md 或 script.py，不要写绝对路径。";
    }

    @Override
    public Map<String, Object> toParams() {
        Map<String, Object> filePath = new HashMap<>();
        filePath.put("type", "string");
        filePath.put("description", "工作区内相对路径，如 _system/scenes/手机壳-618主图.md 或 report.html");

        Map<String, Object> parameters = new HashMap<>();
        parameters.put("type", "object");
        Map<String, Object> properties = new HashMap<>();
        properties.put("file_path", filePath);
        parameters.put("properties", properties);
        parameters.put("required", Collections.singletonList("file_path"));
        return parameters;
    }

    @Override
    public Object execute(Object input) {
        try {
            Map<String, Object> params = (Map<String, Object>) input;
            String filePath = (String) params.getOrDefault("file_path", "");
            if (filePath.isEmpty()) {
                return "read_file 执行失败：file_path 参数不能为空";
            }
            String relative = SandboxPathUtils.normalizeRelativePath(filePath);
            StorageTemplate manager = SpringContextHolder.getApplicationContext().getBean(StorageTemplate.class);
            String content = manager.readFile(agentContext.getSessionId(), relative);
            if (content == null) {
                return "read_file 读取失败: 文件不存在或 Sidecar 无响应 — " + relative;
            }
            log.info("{} read_file success path={} len={}", agentContext.getRequestId(), relative, content.length());
            return "文件内容 (" + relative + "):\n" + content;
        } catch (IllegalArgumentException e) {
            return "read_file 参数错误: " + e.getMessage();
        } catch (Exception e) {
            log.error("{} read_file error", agentContext.getRequestId(), e);
            return "read_file 执行异常: " + e.getMessage();
        }
    }
}
