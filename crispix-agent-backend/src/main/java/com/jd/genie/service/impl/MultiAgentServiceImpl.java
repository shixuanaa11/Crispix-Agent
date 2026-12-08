package com.jd.genie.service.impl;

import com.alibaba.fastjson.JSON;
import com.alibaba.fastjson.JSONObject;
import com.jd.genie.agent.enums.AgentType;
import com.jd.genie.agent.enums.AutoBotsResultStatus;
import com.jd.genie.agent.enums.ResponseTypeEnum;
import com.jd.genie.config.GenieConfig;
import com.jd.genie.data.Service.PictureService;
import com.jd.genie.data.entity.Picture;
import com.jd.genie.handler.AgentResponseHandler;
import com.jd.genie.agent.stream.AgentStreamEventAppender;
import com.jd.genie.agent.stream.MessageSessionRunCoordinator;
import com.jd.genie.model.dto.AutoBotsResult;
import com.jd.genie.model.dto.FileInformation;
import com.jd.genie.model.multi.EventResult;
import com.jd.genie.model.req.AgentRequest;
import com.jd.genie.model.req.GptQueryReq;
import com.jd.genie.model.response.AgentResponse;
import com.jd.genie.model.response.GptProcessResult;
import com.jd.genie.service.IMultiAgentService;
import com.jd.genie.util.ChateiUtils;
import lombok.extern.slf4j.Slf4j;
import okhttp3.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import org.springframework.util.CollectionUtils;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

/**
 * 多智能体服务实现类
 * 负责将前端请求转换为智能体请求，并通过HTTP调用智能体处理接口
 */
@Slf4j
@Component
public class MultiAgentServiceImpl implements IMultiAgentService {
    
    @Autowired
    private GenieConfig genieConfig;
    
    @Autowired
    private Map<AgentType, AgentResponseHandler> handlerMap;
    
    @Autowired
    private PictureService pictureService;

    @Autowired
    private MessageSessionRunCoordinator messageSessionRunCoordinator;

    @Autowired
    private AgentStreamEventAppender agentStreamEventAppender;


    @Override
    public AutoBotsResult searchForAgentRequest(GptQueryReq gptQueryReq, SseEmitter sseEmitter) {
        // 把前端的请求请求类变成模型请求类
        AgentRequest agentRequest = buildAgentRequest(gptQueryReq);
        log.info("{} start handle Agent request: {}", gptQueryReq.getRequestId(), JSON.toJSONString(agentRequest));
        try {
            handleMultiAgentRequest(agentRequest, sseEmitter);
        } catch (Exception e) {
            log.error("{}, error in requestMultiAgent,errorMsg: {}", gptQueryReq.getRequestId(), e.getMessage(), e);
            throw e;
        } finally {
            log.info("{}, agent.query.web.singleRequest end, requestId: {}", gptQueryReq.getRequestId(), JSON.toJSONString(gptQueryReq));
        }

        return ChateiUtils.toAutoBotsResult(agentRequest, AutoBotsResultStatus.loading.name());
    }

    public void handleMultiAgentRequest(AgentRequest autoReq,SseEmitter sseEmitter) {
        long startTime = System.currentTimeMillis();
        // 封装http连接的参数
        Request request = buildHttpRequest(autoReq);
        log.info("{} agentRequest:{}", autoReq.getRequestId(), JSON.toJSONString(request));
        // 创建http连接,并封装响应结果，使其可以流式返回，还保证不阻塞线程
        OkHttpClient client = new OkHttpClient.Builder()
                .connectTimeout(60, TimeUnit.SECONDS) // 设置连接超时时间为 60 秒
                .readTimeout(genieConfig.getSseClientReadTimeout(), TimeUnit.SECONDS)    // 设置读取超时时间为 60 秒
                .writeTimeout(1800, TimeUnit.SECONDS)   // 设置写入超时时间为 60 秒
                .callTimeout(genieConfig.getSseClientConnectTimeout(), TimeUnit.SECONDS)    // 设置调用超时时间为 60 秒
                .build();

        client.newCall(request).enqueue(new Callback() {
            @Override
            public void onFailure(Call call, IOException e) {
                log.error("onFailure {}", e.getMessage(), e);
                failAndCloseSse(autoReq, sseEmitter, "智能体服务连接失败: " + e.getMessage());
            }

            @Override
            public void onResponse(Call call, Response response) {
                List<AgentResponse> agentRespList = new ArrayList<>();
                EventResult eventResult = new EventResult();
                ResponseBody responseBody = response.body();
                if (responseBody == null) {
                    log.error("{} auto agent empty response body", autoReq.getRequestId());
                    failAndCloseSse(autoReq, sseEmitter, "智能体返回空响应");
                    return;
                }

                boolean finished = false;
                try {
                    if (!response.isSuccessful()) {
                        String errBody = responseBody.string();
                        log.error("{}, response body is failed: {}", autoReq.getRequestId(), errBody);
                        failAndCloseSse(autoReq, sseEmitter, "智能体调用失败 (HTTP " + response.code() + ")");
                        return;
                    }

                    String line;
                    BufferedReader reader = new BufferedReader(
                            new InputStreamReader(responseBody.byteStream(), StandardCharsets.UTF_8)
                    );

                    while ((line = reader.readLine()) != null) {
                        if (!line.startsWith("data:")) {
                            continue;
                        }

                        String data = line.substring(5);
                        if (data.equals("[DONE]")) {
                            log.info("{} data equals with [DONE] {}:", autoReq.getRequestId(), data);
                            break;
                        }

                        if (data.startsWith("heartbeat")) {
                            GptProcessResult result = buildHeartbeatData(autoReq.getRequestId());
                            sseEmitter.send(result);
                            log.info("{} heartbeat-data: {}", autoReq.getRequestId(), data);
                            continue;
                        }

                        log.info("{} recv from autocontroller: {}", autoReq.getRequestId(), data);
                        AgentResponse agentResponse = JSON.parseObject(data, AgentResponse.class);
                        AgentType agentType = AgentType.fromCode(autoReq.getAgentType());
                        AgentResponseHandler handler = handlerMap.get(agentType);
                        GptProcessResult result = handler.handle(autoReq, agentResponse,agentRespList, eventResult);
                        sseEmitter.send(result);
                        if (result.isFinished()) {
                            finished = true;
                            // 记录任务执行时间
                            log.info("{} task total cost time:{}ms", autoReq.getRequestId(), System.currentTimeMillis() - startTime);
                            sseEmitter.complete();
                        }
                    }
                    if (!finished) {
                        log.warn("{} auto agent stream ended without finished event", autoReq.getRequestId());
                        failAndCloseSse(autoReq, sseEmitter, "智能体执行异常中断，请重试");
                    }
                } catch (Exception e) {
                    log.error("{} handleMultiAgentRequest error", autoReq.getRequestId(), e);
                    failAndCloseSse(autoReq, sseEmitter, "智能体执行异常: " + e.getMessage());
                }
            }
        });
    }

    private void failAndCloseSse(AgentRequest autoReq, SseEmitter sseEmitter, String errMsg) {
        try {
            markRunFailed(autoReq);
        } catch (Exception ex) {
            log.warn("markRunFailed error: {}", ex.getMessage());
        }
        try {
            sseEmitter.send(buildDefaultAutobotsResult(autoReq, errMsg));
        } catch (Exception ex) {
            log.debug("send error event to sseEmitter failed: {}", ex.getMessage());
        }
        try {
            sseEmitter.complete();
        } catch (Exception ex) {
            log.debug("complete sseEmitter failed: {}", ex.getMessage());
        }
    }

    private void markRunFailed(AgentRequest autoReq) {
        if (autoReq == null || autoReq.getSessionId() == null) {
            return;
        }
        messageSessionRunCoordinator.markFailed(autoReq.getSessionId());
        agentStreamEventAppender.resetSessionSeq(autoReq.getSessionId());
    }

    /**
     * 创建 封装http连接参数
     * @param autoReq
     * @return
     */
    private Request buildHttpRequest(AgentRequest autoReq) {
        String reqId = autoReq.getRequestId();
        autoReq.setRequestId(autoReq.getRequestId());
        // 执行智能体调度的连接
        String url = "http://127.0.0.1:8080/AutoAgent";
        RequestBody body = RequestBody.create(
                MediaType.parse("application/json"),
                JSONObject.toJSONString(autoReq)
        );
        autoReq.setRequestId(reqId);
        return new Request.Builder().url(url).post(body).build();
    }

    private GptProcessResult buildDefaultAutobotsResult(AgentRequest autoReq, String errMsg) {
        GptProcessResult result = new GptProcessResult();
        boolean isRouter = AgentType.ROUTER.getValue().equals(autoReq.getAgentType());
        if (isRouter) {
            result.setStatus("success");
            result.setFinished(true);
            result.setResponse(errMsg);
            result.setTraceId(autoReq.getRequestId());
        } else {
            result.setResultMap(new HashMap<>());
            result.setStatus("failed");
            result.setFinished(true);
            result.setErrorMsg(errMsg);
        }
        return result;
    }

    /**
     * 构建智能体请求对象
     * 将前端请求转换为智能体可识别的请求格式
     */
    private AgentRequest buildAgentRequest(GptQueryReq req) {
        AgentRequest request = new AgentRequest();
        request.setRequestId(req.getTraceId());
        // 透传 appId，供消息持久化层落库 conversation_id 使用
        request.setAppId(req.getAppId());
        // 透传 sessionId，保证 message.session_id 与 message_session.session_id 一致
        request.setSessionId(req.getSessionId());
        request.setUserId(req.getUser());
        request.setErp(req.getUser());
        request.setQuery(req.getQuery());
        request.setAgentType(req.getDeepThink() == 0 ? 5 : 3);
        request.setSopPrompt(request.getAgentType() == 3 ? genieConfig.getGenieSopPrompt() : "");
        request.setBasePrompt(request.getAgentType() == 5 ? genieConfig.getGenieBasePrompt() : "");
        request.setIsStream(true);
        request.setOutputStyle(req.getOutputStyle());
        // 透传工具选择列表（供 AutoAgent 构建 ToolCollection 时按需启用）
        request.setToolIds(req.getToolIds());
        // 透传用户本轮选择的 skill keys（供 AgentContext 注入 skill 指令）
        request.setSkillIds(req.getSkillIds());

        // 构建附件信息
        request.setUploadFiles(buildUploadFiles(req.getFileId()));

        return request;
    }

    /**
     * 根据fileId列表构建附件信息
     * 查询数据库获取图片完整信息并转换为FileInformation
     *
     * @param fileIds 文件ID列表
     * @return FileInformation列表
     */
    private List<FileInformation> buildUploadFiles(List<String> fileIds) {
        if (CollectionUtils.isEmpty(fileIds)) {
            return new ArrayList<>();
        }

        // 批量查询图片信息
        List<Picture> pictures = pictureService.getPicturesByFileIds(fileIds);
        if (CollectionUtils.isEmpty(pictures)) {
            return new ArrayList<>();
        }
        // 转换为FileInformation列表
        return pictures.stream()
                .map(this::convertPictureToFileInformation)
                .collect(Collectors.toList());
    }

    /**
     * 将Picture实体转换为FileInformation
     */
    private FileInformation convertPictureToFileInformation(Picture picture) {
        return FileInformation.builder()
                .fileId(picture.getId())
                .fileName(picture.getName())
                .ossUrl(picture.getUrl())
                .fileSize(picture.getPicSize() != null ? picture.getPicSize().intValue() : null)
                .fileType(convertFormatToMimeType(picture.getPicFormat()))
                .fileDesc(buildFileDescription(picture))
                .build();
    }

    /**
     * 构建图片描述信息
     * 包含图片尺寸信息
     */
    private String buildFileDescription(Picture picture) {
        if (picture.getPicWidth() != null && picture.getPicHeight() != null) {
            return "尺寸: " + picture.getPicWidth() + "x" + picture.getPicHeight() + "px";
        }
        return null;
    }

    /**
     * 将图片格式转换为MIME类型
     */
    private String convertFormatToMimeType(String format) {
        if (format == null || format.isEmpty()) {
            return "image";
        }
        
        String lowerFormat = format.toLowerCase();
        switch (lowerFormat) {
            case "png":
                return "image/png";
            case "jpg":
            case "jpeg":
                return "image/jpeg";
            case "gif":
                return "image/gif";
            case "webp":
                return "image/webp";
            case "bmp":
                return "image/bmp";
            default:
                return "image/" + lowerFormat;
        }
    }



    private GptProcessResult buildHeartbeatData(String requestId) {
        GptProcessResult result = new GptProcessResult();
        result.setFinished(false);
        result.setStatus("success");
        result.setResponseType(ResponseTypeEnum.text.name());
        result.setResponse("");
        result.setResponseAll("");
        result.setUseTimes(0);
        result.setUseTokens(0);
        result.setReqId(requestId);
        result.setPackageType("heartbeat");
        result.setEncrypted(false);
        return result;
    }
}
