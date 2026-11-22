package com.jd.genie.agent.tool.common;

import com.jd.genie.agent.agent.AgentContext;
import com.jd.genie.agent.storage.StorageTemplate;
import com.jd.genie.agent.tool.BaseTool;
import com.jd.genie.agent.util.SpringContextHolder;
import lombok.Data;
import lombok.extern.slf4j.Slf4j;

import java.util.Collections;
import java.util.HashMap;
import java.util.Map;

@Slf4j
@Data
public class BashTool implements BaseTool {
    private AgentContext agentContext;

    @Override
    public String getName() {
        return "bash_tool";
    }

    @Override
    public String getToolType() {
        return "bash";
    }

    @Override
    public String getDisplayName() {
        return "Bash执行";
    }

    @Override
    public String getDescription() {
        return "在沙箱工作区执行 Bash 命令（Python、Shell、npm 等）。命令在工作区根目录下执行。";
    }

    @Override
    public Map<String, Object> toParams() {
        Map<String, Object> command = new HashMap<>();
        command.put("type", "string");
        command.put("description", "要执行的 Bash 命令");

        Map<String, Object> parameters = new HashMap<>();
        parameters.put("type", "object");
        Map<String, Object> properties = new HashMap<>();
        properties.put("command", command);
        parameters.put("properties", properties);
        parameters.put("required", Collections.singletonList("command"));
        return parameters;
    }

    @Override
    public Object execute(Object input) {
        try {
            Map<String, Object> params = (Map<String, Object>) input;
            String command = (String) params.getOrDefault("command", "");
            if (command.isEmpty()) {
                return "bash_tool 执行失败：command 参数不能为空";
            }
            StorageTemplate manager = SpringContextHolder.getApplicationContext().getBean(StorageTemplate.class);
            StorageTemplate.BashResult result =
                    manager.exec(agentContext.getSessionId(), command);
            log.info("{} bash_tool exitCode={}", agentContext.getRequestId(), result.exitCode());

            StringBuilder sb = new StringBuilder();
            sb.append("Bash 命令执行完成\n");
            sb.append("退出码: ").append(result.exitCode()).append("\n");
            if (result.stdout() != null && !result.stdout().isEmpty()) {
                sb.append("标准输出:\n").append(result.stdout()).append("\n");
            }
            if (result.stderr() != null && !result.stderr().isEmpty()) {
                sb.append("标准错误:\n").append(result.stderr()).append("\n");
            }
            return sb.toString();
        } catch (Exception e) {
            log.error("{} bash_tool error", agentContext.getRequestId(), e);
            return "bash_tool 执行异常: " + e.getMessage();
        }
    }
}
