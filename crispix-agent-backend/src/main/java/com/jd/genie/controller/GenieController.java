package com.jd.genie.controller;

import com.alibaba.fastjson.JSON;
import com.jd.genie.agent.agent.AgentContext;
import com.jd.genie.agent.printer.Printer;
import com.jd.genie.agent.printer.SSEPrinter;
import com.jd.genie.agent.tool.ToolCollection;
import com.jd.genie.agent.tool.image.SeedDreamTool;
import com.jd.genie.agent.tool.image.GptImage2Tool;
import com.jd.genie.agent.tool.image.NanoBanana2Tool;
import com.jd.genie.agent.tool.imageOCR.ImageOcrTool;
import com.jd.genie.agent.tool.promptOptimization.PromptOptTool;
import com.jd.genie.agent.tool.common.BashTool;
import com.jd.genie.agent.tool.common.EditFileTool;
import com.jd.genie.agent.tool.common.ReadFileTool;
import com.jd.genie.agent.tool.common.SkillReadTool;
import com.jd.genie.agent.tool.common.WriteFileTool;
import com.jd.genie.agent.tool.memory.ConversationSearchTool;
import com.jd.genie.agent.tool.memory.MemorySearchTool;
import com.jd.genie.agent.util.DateUtil;
import com.jd.genie.agent.util.ThreadUtil;
import com.jd.genie.common.AgentSelectableToolEnum;
import com.jd.genie.common.BaseResponse;
import com.jd.genie.common.ResultUtils;
import com.jd.genie.config.GenieConfig;
import com.jd.genie.model.dto.FileInformation;
import com.jd.genie.model.req.AgentRequest;
import com.jd.genie.model.req.GptQueryReq;
import com.jd.genie.agent.stream.AgentStreamEventAppender;
import com.jd.genie.agent.stream.AgentStreamReplayService;
import com.jd.genie.agent.stream.MessageSessionRunCoordinator;
import com.jd.genie.model.response.AgentStreamEventsResponse;
import com.jd.genie.annotation.RequireMember;
import com.jd.genie.service.AgentHandlerService;
import com.jd.genie.service.IGptProcessService;
import com.jd.genie.service.MessagePersistenceService;
import com.jd.genie.service.impl.AgentHandlerFactory;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.UnsupportedEncodingException;
import java.util.*;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

@Slf4j
@RestController
@RequestMapping("/")
public class GenieController {
    private final ScheduledExecutorService executor = Executors.newScheduledThreadPool(5);
    private static final long HEARTBEAT_INTERVAL = 10_000L; // 10秒心跳间隔
    @Autowired
    protected GenieConfig genieConfig;
    @Autowired
    private AgentHandlerFactory agentHandlerFactory;
    @Autowired
    private IGptProcessService gptProcessService;
    @Autowired
    private MessagePersistenceService messagePersistenceService;

    @Autowired
    private MessageSessionRunCoordinator messageSessionRunCoordinator;

    @Autowired
    private AgentStreamEventAppender agentStreamEventAppender;

    @Autowired
    private AgentStreamReplayService agentStreamReplayService;

    /**
     * 获取智能体可选择的工具列表（用于前端页面加载时渲染选择项）
     */
    @GetMapping("/agent/selectable-tools")
    public BaseResponse<List<AgentSelectableToolEnum.ToolOption>> getSelectableAgentTools() {
        return ResultUtils.success(AgentSelectableToolEnum.toOptions());
    }


    /**
     * 开启SSE心跳
     * @param emitter
     * @param requestId
     * @return
     */
    private ScheduledFuture<?> startHeartbeat(SseEmitter emitter, String requestId) {
        return executor.scheduleAtFixedRate(() -> {
            try {
                // 发送心跳消息
                log.info("{} send heartbeat", requestId);
                emitter.send("heartbeat");
            } catch (Exception e) {
                // 发送心跳失败，关闭连接
                log.error("{} heartbeat failed, closing connection", requestId, e);
                emitter.completeWithError(e);
            }
        }, HEARTBEAT_INTERVAL, HEARTBEAT_INTERVAL, TimeUnit.MILLISECONDS);
    }



    /**
     * 注册SSE事件
     * @param emitter
     * @param requestId
     * @param heartbeatFuture
     */
    private void registerSSEMonitor(SseEmitter emitter, String requestId, ScheduledFuture<?> heartbeatFuture) {
        // 监听SSE异常事件
        emitter.onCompletion(() -> {
            log.info("{} SSE connection completed normally", requestId);
            heartbeatFuture.cancel(true);
        });

        // 监听连接超时事件
        emitter.onTimeout(() -> {
            log.info("{} SSE connection timed out", requestId);
            heartbeatFuture.cancel(true);
            emitter.complete();
        });

        // 监听连接错误事件
        emitter.onError((ex) -> {
            log.info("{} SSE connection error: ", requestId, ex);
            heartbeatFuture.cancel(true);
            emitter.completeWithError(ex);
        });
    }


    /**
     * 执行智能体调度
     * @param request
     * @return
     * @throws UnsupportedEncodingException
     */
    @PostMapping("/AutoAgent")
    @RequireMember(name = "智能体调度")
    public SseEmitter AutoAgent(@RequestBody AgentRequest request) throws UnsupportedEncodingException {

        log.info("{} auto agent request: {}", request.getRequestId(), JSON.toJSONString(request));

        // 3分钟超时
        Long AUTO_AGENT_SSE_TIMEOUT = 3 * 60 * 1000L;

        SseEmitter emitter = new SseEmitter(AUTO_AGENT_SSE_TIMEOUT);
        // SSE心跳
        ScheduledFuture<?> heartbeatFuture = startHeartbeat(emitter, request.getRequestId());
        // 监听SSE事件
        registerSSEMonitor(emitter, request.getRequestId(), heartbeatFuture);
        // 拼接输出类型
        request.setQuery(handleOutputStyle(request));
        // 执行调度引擎，构建全局上下文记忆
        ThreadUtil.execute(() -> {
            try {
                Printer printer = new SSEPrinter(emitter, request, request.getAgentType());
                AgentContext agentContext = AgentContext.builder()
                        .requestId(request.getRequestId())
                        // sessionId 作为工作区隔离键（沙箱/文件工具/技能缓存），
                        // 必须与 conversation 绑定（appId），保证同一对话内沙箱可复用。
                        .sessionId(request.getAppId())
                        .conversationId(request.getAppId())
                        .userId(request.getEffectiveUserId())
                        .printer(printer)
                        .query(request.getQuery())
                        .task("")
                        .dateInfo(DateUtil.CurrentDateInfo())
                        .productFiles(new ArrayList<>())
                        .taskProductFiles(new ArrayList<>())
                        .uploadFiles(extractUploadFiles(request))
                        .sopPrompt(request.getSopPrompt())
                        .basePrompt(request.getBasePrompt())
                        .agentType(request.getAgentType())
                        .isStream(Objects.nonNull(request.getIsStream()) ? request.getIsStream() : false)
                        .skillIds(request.getSkillIds())
.build();

            // 记忆系统模式声明（本请求入口处一次打清，便于联调定位）
            if (genieConfig.isMemoryEnabled()) {
                log.info("[MemoryV2][Boot] ★ 本请求启用 Memory v2 ★ requestId={} conversationId={} sessionId={} "
                                + "checkpoint={} agentType={}",
                        request.getRequestId(),
                        request.getAppId(),
                        request.getSessionId(),
                        genieConfig.isShortTermCheckpointEnabled(),
                        request.getAgentType());
            } else {
                log.info("[Memory][Boot] memory.enabled=false requestId={} conversationId={} agentType={}",
                        request.getRequestId(), request.getAppId(), request.getAgentType());
            }

            // 构建工具列表
                agentContext.setToolCollection(buildToolCollection(agentContext, request));
                // 根据数据类型获取对应的处理器,现在有两个handler分别是react和plan and execute
                AgentHandlerService handler = agentHandlerFactory.getHandler(agentContext, request);
                try {
                    // 执行处理逻辑
                    handler.handle(agentContext, request);
                } finally {
                    try {
                        messagePersistenceService.flushConversationLlmTokens(request);
                    } catch (Exception flushEx) {
                        log.warn("{} flush conversation LLM tokens failed: {}", request.getRequestId(), flushEx.getMessage());
                    }
                }
                // 关闭连接
                emitter.complete();

            } catch (Exception e) {
                log.error("{} auto agent error", request.getRequestId(), e);
                try {
                    messageSessionRunCoordinator.markFailed(request.getSessionId());
                } catch (Exception markEx) {
                    log.warn("{} markFailed error: {}", request.getRequestId(), markEx.getMessage());
                }
                try {
                    agentStreamEventAppender.resetSessionSeq(request.getSessionId());
                } catch (Exception seqEx) {
                    log.warn("{} resetSessionSeq error: {}", request.getRequestId(), seqEx.getMessage());
                }
                try {
                    emitter.complete();
                } catch (Exception closeEx) {
                    log.debug("{} close emitter on error: {}", request.getRequestId(), closeEx.getMessage());
                }
            }
        });

        return emitter;
    }


    /**
     * 在提示词后面加上说明
     * html模式： query+以 html展示
     * docs模式：query+以 markdown展示
     * table 模式: query+以 excel 展示
     */
    private String handleOutputStyle(AgentRequest request) {
        String query = request.getQuery();
        Map<String, String> outputStyleMap = genieConfig.getOutputStylePrompts();
        if (!StringUtils.isEmpty(request.getOutputStyle())) {
            query += outputStyleMap.computeIfAbsent(request.getOutputStyle(), k -> "");
        }
        return query;
    }




    /**
     * 从请求中提取用户上传的附件列表
     *
     * @param request AgentRequest请求对象
     * @return 用户上传的附件列表
     */
    private List<FileInformation> extractUploadFiles(AgentRequest request) {
        if (request == null || request.getUploadFiles() == null) {
            return new ArrayList<>();
        }
        return request.getUploadFiles();
    }

    /**
     * 构建工具列表
     *
     * @param agentContext
     * @param request
     * @return
     */
    private ToolCollection buildToolCollection(AgentContext agentContext, AgentRequest request) {

        ToolCollection toolCollection = new ToolCollection();
        toolCollection.setAgentContext(agentContext);

        // 前端可指定本次允许使用的工具（不传/空则使用默认：全部启用）
        Set<String> selectedToolIds = new HashSet<>();
        if (request != null && request.getToolIds() != null) {
            for (String id : request.getToolIds()) {
                if (id != null && !id.trim().isEmpty()) {
                    selectedToolIds.add(id.trim().toLowerCase(Locale.ROOT));
                }
            }
        }
        // toolIds 包含 "auto" 时，视为默认模式：启用全部工具
        boolean useDefaultTools = selectedToolIds.isEmpty() || selectedToolIds.contains("auto");
        boolean enableSeedDream = useDefaultTools || selectedToolIds.contains("seeddream");
        boolean enableGptImage2 = useDefaultTools || selectedToolIds.contains("gptimage2");
        boolean enableNanoBanana2 = useDefaultTools || selectedToolIds.contains("nanobanana2") || selectedToolIds.contains("nanobana2");


        // default tool
        List<String> agentToolList = Arrays.asList(genieConfig.getMultiAgentToolListMap()
                .getOrDefault("default", "search,code,report").split(","));
        if (!agentToolList.isEmpty()) {

            // 加入图像编辑工具
            SeedDreamTool seedDreamTool = new SeedDreamTool();
            seedDreamTool.setAgentContext(agentContext);
            // 加入文生图工具
            GptImage2Tool gptImage2Tool = new GptImage2Tool();
            NanoBanana2Tool nanoBanana2Tool = new NanoBanana2Tool();
            gptImage2Tool.setAgentContext(agentContext);
            nanoBanana2Tool.setAgentContext(agentContext);
            // 加入视觉理解工具
            ImageOcrTool imageOcrTool = new ImageOcrTool();
            imageOcrTool.setAgentContext(agentContext);
            // 加入提示词调优工具
            PromptOptTool promptOptTool = new PromptOptTool();
            promptOptTool.setAgentContext(agentContext);

            // Skill 读取工具（MVP）
            SkillReadTool skillReadTool = new SkillReadTool();
            skillReadTool.setAgentContext(agentContext);

            if (enableSeedDream) {
                toolCollection.addTool(seedDreamTool);
            }
            if (enableGptImage2) {
                toolCollection.addTool(gptImage2Tool);
            }
            if (enableNanoBanana2) {
                toolCollection.addTool(nanoBanana2Tool);
            }
            toolCollection.addTool(imageOcrTool);
            toolCollection.addTool(promptOptTool);
            toolCollection.addTool(skillReadTool);



            // 沙箱 Bash 工具
            BashTool bashTool = new BashTool();
            bashTool.setAgentContext(agentContext);
            toolCollection.addTool(bashTool);

            // 沙箱文件读写工具
            ReadFileTool readFileTool = new ReadFileTool();
            readFileTool.setAgentContext(agentContext);
            toolCollection.addTool(readFileTool);

            WriteFileTool writeFileTool = new WriteFileTool();
            writeFileTool.setAgentContext(agentContext);
            toolCollection.addTool(writeFileTool);

            EditFileTool editFileTool = new EditFileTool();
            editFileTool.setAgentContext(agentContext);
            toolCollection.addTool(editFileTool);

            // 记忆检索工具（对齐腾讯 4-E）：memory_search 搜 L1，conversation_search 搜 L0；core 关闭时不注册
            if (genieConfig.isMemoryCoreEnabled()) {
                MemorySearchTool memorySearchTool = new MemorySearchTool();
                memorySearchTool.setAgentContext(agentContext);
                toolCollection.addTool(memorySearchTool);

                ConversationSearchTool conversationSearchTool = new ConversationSearchTool();
                conversationSearchTool.setAgentContext(agentContext);
                toolCollection.addTool(conversationSearchTool);
            }

        }

        // 注释MCP工具初始化，保留作为扩展
        /*
        // mcp tool
        try {
            McpTool mcpTool = new McpTool();
            mcpTool.setAgentContext(agentContext);
            for (String mcpServer : genieConfig.getMcpServerUrlArr()) {
                String listToolResult = mcpTool.listTool(mcpServer);
                if (listToolResult.isEmpty()) {
                    log.error("{} mcp server {} invalid", agentContext.getRequestId(), mcpServer);
                    continue;
                }

                JSONObject resp = JSON.parseObject(listToolResult);
                if (resp.getIntValue("code") != 200) {
                    log.error("{} mcp serve {} code: {}, message: {}", agentContext.getRequestId(), mcpServer,
                            resp.getIntValue("code"), resp.getString("message"));
                    continue;
                }
                JSONArray data = resp.getJSONArray("data");
                if (data.isEmpty()) {
                    log.error("{} mcp serve {} code: {}, message: {}", agentContext.getRequestId(), mcpServer,
                            resp.getIntValue("code"), resp.getString("message"));
                    continue;
                }
                for (int i = 0; i < data.size(); i++) {
                    JSONObject tool = data.getJSONObject(i);
                    String method = tool.getString("name");
                    String description = tool.getString("description");
                    String inputSchema = tool.getString("inputSchema");
                    toolCollection.addMcpTool(method, description, inputSchema, mcpServer);
                }
            }
        } catch (Exception e) {
            log.error("{} add mcp tool failed", agentContext.getRequestId(), e);
        }
        */

        return toolCollection;
    }

    /**
     * 探活接口
     *
     * @return
     */
    @RequestMapping(value = "/web/health", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public ResponseEntity<String> health() {
        return ResponseEntity.ok("ok");
    }


    /**
     * 处理Agent流式增量查询请求，返回SSE事件流
     * @param params 查询请求参数对象，包含GPT查询所需信息
     * @param request HTTP请求对象，用于获取登录用户信息
     * @return 返回SSE事件发射器，用于流式传输增量响应结果
     */
    @RequestMapping(value = "/web/api/v1/gpt/queryAgentStreamIncr", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    @RequireMember(name = "智能体流式查询")
    public SseEmitter queryAgentStreamIncr(@RequestBody GptQueryReq params, HttpServletRequest request) {
        return gptProcessService.queryMultiAgentIncrStream(params, request);
    }

    /**
     * Poll Agent SSE 流式事件，供断线续看。
     *
     * @param sessionId 消息段 ID，不能为 null
     * @param sinceSeq  已消费的最大 seq，默认 0 表示全量回放
     * @return 回放响应，含 runStatus 与增量 events
     */
    @GetMapping("/web/api/v1/gpt/stream/events")
    @RequireMember(name = "Agent流式事件回放")
    public BaseResponse<AgentStreamEventsResponse> replayStreamEvents(
            @org.springframework.web.bind.annotation.RequestParam("sessionId") String sessionId,
            @org.springframework.web.bind.annotation.RequestParam(value = "sinceSeq", defaultValue = "0") int sinceSeq) {
        return ResultUtils.success(agentStreamReplayService.replay(sessionId, sinceSeq));
    }



}

