package com.jd.genie.agent.printer;

import com.alibaba.fastjson.JSON;
import com.jd.genie.agent.enums.AgentType;
import com.jd.genie.agent.llm.LLM;
import com.jd.genie.agent.util.StringUtil;
import com.jd.genie.model.req.AgentRequest;
import com.jd.genie.model.response.AgentResponse;
import lombok.Setter;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.beans.BeanUtils;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.util.HashMap;
import java.util.Map;
import java.util.Objects;

@Slf4j
@Setter
public class SSEPrinter implements Printer {
    private SseEmitter emitter;
    private AgentRequest request;
    private Integer agentType;

    public SSEPrinter(SseEmitter emitter, AgentRequest request, Integer agentType) {
        this.emitter = emitter;
        this.request = request;
        this.agentType = agentType;
    }

    private static void applyLlmUsage(AgentResponse response, LLM.Usage usage) {
        if (usage == null) {
            return;
        }
        if (usage.getPromptTokens() != null) {
            response.setInputTokens(usage.getPromptTokens());
        }
        if (usage.getCompletionTokens() != null) {
            response.setOutputTokens(usage.getCompletionTokens());
        }
        if (usage.getTotalTokens() != null) {
            response.setTotalTokens(usage.getTotalTokens());
        }
    }

    @Override
    public void send(String messageId, String messageType, Object message, String digitalEmployee, Boolean isFinal, LLM.Usage usage) {
        try {
            // 检查emitter状态
            if (emitter == null) {
                log.warn("{} SSE emitter is null, cannot send message", request.getRequestId());
                return;
            }
            
            // 使用反射或其他方式检查emitter是否已完成
            // 由于Spring没有提供直接的状态检查方法，我们需要捕获异常
            
            if (Objects.isNull(messageId)) {
                messageId = StringUtil.getUUID();
            }
            log.info("{} sse send {} {} {}", request.getRequestId(), messageType, message, digitalEmployee);
            boolean finish = "result".equals(messageType);
            Map<String, Object> resultMap = new HashMap<>();
            resultMap.put("agentType", agentType);
            AgentResponse response = AgentResponse.builder()
                    .requestId(request.getRequestId())
                    .messageId(messageId)
                    .messageType(messageType)
                    .messageTime(String.valueOf(System.currentTimeMillis()))
                    .resultMap(resultMap)
                    .finish(finish)
                    .isFinal(isFinal)
                    .build();
            applyLlmUsage(response, usage);
            if (!StringUtils.isEmpty(digitalEmployee)) {
                response.setDigitalEmployee(digitalEmployee);
            }
            switch (messageType) {
                case "tool_thought":
                    response.setToolThought((String) message);
                    break;
                case "task":
                    response.setTask(((String) message).replaceAll("^执行顺序(\\d+)\\.\\s?", ""));
                    break;
                case "task_summary":
                    if (message instanceof Map) {
                        @SuppressWarnings("unchecked")
                        Map<String, Object> taskSummary = (Map<String, Object>) message;
                        Object summary = taskSummary.get("taskSummary");
                        response.setResultMap(taskSummary);
                        response.setTaskSummary(summary != null ? summary.toString() : null);
                    } else {
                        log.error("ssePrinter task_summary format is illegal");
                    }
                    break;
                case "plan_thought":
                    response.setPlanThought((String) message);
                    break;
                case "plan":
                    AgentResponse.Plan plan = new AgentResponse.Plan();
                    BeanUtils.copyProperties(message, plan);
                    response.setPlan(AgentResponse.formatSteps(plan));
                    break;
                case "tool_result": {
                    AgentResponse.ToolResult tr = (AgentResponse.ToolResult) message;
                    response.setToolResult(tr);
                    // 将工具产物结构化数据写入 resultMap，持久化层据此存储图像 URL 等信息
                    if (tr.getPayload() != null) {
                        response.setResultMap(tr.getPayload());
                    }
                    break;
                }
                case "image":
                case "file":
                case "image_ocr":
                case "prompt_opt_tool":
                case "skill":
                case "ask_user_question": {
                    // message 是 ToolResult，payload 为具体产物数据（如 ImageToolResult 序列化结果）
                    AgentResponse.ToolResult tr = (AgentResponse.ToolResult) message;
                    response.setToolResult(tr);
                    if (tr.getPayload() != null) {
                        response.setResultMap(tr.getPayload());
                        response.getResultMap().put("agentType", agentType);
                    }
                    break;
                }
                case "agent_stream":
                    response.setResult((String) message);
                    break;
                case "result":
                    if (message instanceof String) {
                        response.setResult((String) message);
                    } else if (message instanceof Map) {
                        @SuppressWarnings("unchecked")
                        Map<String, Object> taskResult = (Map<String, Object>) message;
                        Object summary = taskResult.get("taskSummary");
                        response.setResultMap(taskResult);
                        response.setResult(summary != null ? summary.toString() : null);
                    } else {
                        Map<String, Object> taskResult = JSON.parseObject(JSON.toJSONString(message));
                        response.setResultMap(taskResult);
                        response.setResult(taskResult.get("taskSummary").toString());
                    }
                    response.getResultMap().put("agentType", agentType);
                    break;
                case "context_usage":
                    // 上下文窗口用量分层明细（ContextWindowMeter 产出），整体并入 resultMap 供前端渲染
                    if (message instanceof Map) {
                        @SuppressWarnings("unchecked")
                        Map<String, Object> usageMap = (Map<String, Object>) message;
                        response.getResultMap().putAll(usageMap);
                    } else if (message != null) {
                        response.getResultMap().putAll(JSON.parseObject(JSON.toJSONString(message)));
                    }
                    break;
                case "tool_status": {
                    // 工具执行状态事件（running / success / failed），isFinal=false 不入库
                    // message 是 ToolStatusEvent，整体序列化进 resultMap 供前端解析
                    Map<String, Object> statusMap = JSON.parseObject(JSON.toJSONString(message), Map.class);
                    statusMap.put("agentType", agentType);
                    response.setResultMap(statusMap);
                    break;
                }
                default:
                    break;
            }

            emitter.send(response);
        
        } catch (IllegalStateException e) {
            // SSE连接已关闭，记录日志但不抛出异常
            log.warn("{} SSE connection already closed, cannot send message: {}", 
                    request.getRequestId(), e.getMessage());
        } catch (Exception e) {
            log.error("sse send error ", e);
        }
    }

    @Override
    public void send(String messageType, Object message, String digitalEmployee) {
        send(null, messageType, message, digitalEmployee, true);
    }

    @Override
    public void send(String messageType, Object message) {
        send(null, messageType, message, null, true);
    }

    @Override
    public void send(String messageId, String messageType, Object message, Boolean isFinal) {
        send(messageId, messageType, message, null, isFinal);
    }

    @Override
    public void close() {
        emitter.complete();
    }

    @Override
    public void updateAgentType(AgentType agentType) {
        this.agentType = agentType.getValue();
    }
}