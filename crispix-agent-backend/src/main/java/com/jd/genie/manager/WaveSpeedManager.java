package com.jd.genie.manager;

import cn.hutool.core.util.StrUtil;
import com.alibaba.fastjson.JSON;
import com.alibaba.fastjson.JSONObject;
import com.jd.genie.common.ErrorCode;
import com.jd.genie.exception.BusinessException;
import com.jd.genie.model.req.wavespeed.GptImage2Req;
import com.jd.genie.model.req.wavespeed.NanoBananaProReq;
import com.jd.genie.model.req.wavespeed.SeedVrReq;
import com.jd.genie.model.response.wavespeed.GptImage2Response;
import com.jd.genie.model.response.wavespeed.NanoBananaProResponse;
import com.jd.genie.agent.util.RelayErrorUtil;
import com.jd.genie.model.response.wavespeed.SeedVrResponse;
import jakarta.annotation.PostConstruct;
import lombok.extern.slf4j.Slf4j;
import okhttp3.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.util.concurrent.TimeUnit;

@Component
@Slf4j
public class WaveSpeedManager {
    //  Replicate API key
    @Value("${waveSpeed.apikey}")
    private String WAVESPEED_API_KEY;

    // HTTP客户端（带连接池，提升并发性能）
    private OkHttpClient httpClient;

    // 超时时间配置（秒）
    private static final int CONNECT_TIMEOUT = 30;  // 连接超时30秒
    private static final int READ_TIMEOUT = 180;    // 读取超时3分钟（用户建议）
    private static final int WRITE_TIMEOUT = 30;     // 写入超时30秒

    @PostConstruct
    public void init() {
        // 初始化HTTP客户端，配置连接池以提升并发性能
        ConnectionPool connectionPool = new ConnectionPool(50, 5, TimeUnit.MINUTES);
        this.httpClient = new OkHttpClient.Builder()
                .connectionPool(connectionPool)
                .connectTimeout(CONNECT_TIMEOUT, TimeUnit.SECONDS)
                .readTimeout(READ_TIMEOUT, TimeUnit.SECONDS)  // 3分钟读取超时
                .writeTimeout(WRITE_TIMEOUT, TimeUnit.SECONDS)
                .retryOnConnectionFailure(true)
                .build();
        log.info("ReplicateManager HTTP客户端初始化完成，连接池大小: 50, 读取超时: {}秒", READ_TIMEOUT);
    }


    // 异步轮询配置
    private static final long POLL_INTERVAL_MS = 2000L;    // 每2秒轮询一次
    private static final long MAX_POLL_WAIT_MS = 240_000L; // 最多轮询等待4分钟

    // waveSpeed API Base URL
    private static final String WAVESPEED_API_BASE_URL = "https://api.wavespeed.ai/api/v3";

    // 异步任务结果查询地址模板
    private static final String PREDICTION_RESULT_URL_TEMPLATE =
            WAVESPEED_API_BASE_URL + "/predictions/%s/result";

    // seedVR2 图像超分
    private static final String RECRAFT_CRISP_UPSCALE_URL =
            WAVESPEED_API_BASE_URL + "/wavespeed-ai/seedvr2/image";

    // nanoBanana 2 Text-to-image
    private static final String NANOBANANA_2_URL =
            WAVESPEED_API_BASE_URL + "/google/nano-banana-2/text-to-image";

    // nanoBanana 2 Edit
    private static final String NANOBANANA_2_EDIT_URL =
            WAVESPEED_API_BASE_URL + "/google/nano-banana-2/edit";

    // gpt-image-2 Text-to-image
    private static final String GPT_IMAGE_2_URL =
            WAVESPEED_API_BASE_URL + "/openai/gpt-image-2/text-to-image";

    // gpt-image-2 Edit
    private static final String GPT_IMAGE_2_EDIT_URL =
            WAVESPEED_API_BASE_URL + "/openai/gpt-image-2/edit";

    /**
     * 统一封装请求体：使用异步模式（enable_sync_mode=false），避免 WaveSpeed 110 秒同步超时
     */
    private String buildRequestBody(Object req) {
        JSONObject obj = JSON.parseObject(JSON.toJSONString(req));
        obj.put("enable_base64_output", false);
        obj.put("enable_sync_mode", false);
        return obj.toJSONString();
    }

    /**
     * 统一提交异步任务并轮询 /predictions/{id}/result 直到 completed 或 failed
     */
    private <T> T submitAndPoll(String submitUrl, Object req, Class<T> responseClass, String taskLabel) {
        String requestBody = buildRequestBody(req);
        RequestBody body = RequestBody.create(
                MediaType.parse("application/json; charset=utf-8"),
                requestBody
        );
        Request submitReq = new Request.Builder()
                .url(submitUrl)
                .post(body)
                .header("Authorization", "Bearer " + WAVESPEED_API_KEY)
                .header("Content-Type", "application/json")
                .build();

        String submitRespBody;
        try (Response response = httpClient.newCall(submitReq).execute()) {
            submitRespBody = response.body() != null ? response.body().string() : "";
            if (!response.isSuccessful()) {
                log.error("{} 提交请求异常，状态码: {}, 响应: {}", taskLabel, response.code(), submitRespBody);
                throw new BusinessException(ErrorCode.OPERATION_ERROR,
                        RelayErrorUtil.fromHttpBody(response.code(), submitRespBody));
            }
        } catch (IOException e) {
            log.error("{} 提交网络请求异常", taskLabel, e);
            throw new BusinessException(ErrorCode.OPERATION_ERROR, taskLabel + "失败: " + e.getMessage());
        }

        JSONObject submitJson = JSON.parseObject(submitRespBody);
        JSONObject submitData = submitJson != null ? submitJson.getJSONObject("data") : null;
        if (submitData == null) {
            log.error("{} 提交响应缺少 data: {}", taskLabel, submitRespBody);
            throw new BusinessException(ErrorCode.OPERATION_ERROR, taskLabel + "失败: 响应为空");
        }

        String initialStatus = submitData.getString("status");
        if ("completed".equalsIgnoreCase(initialStatus)) {
            return JSON.parseObject(submitRespBody, responseClass);
        }
        if ("failed".equalsIgnoreCase(initialStatus)) {
            String err = StrUtil.blankToDefault(submitData.getString("error"), "任务提交即失败");
            log.error("{} 失败：{}", taskLabel, err);
            throw new BusinessException(ErrorCode.OPERATION_ERROR, taskLabel + "失败: " + err);
        }

        String predictionId = submitData.getString("id");
        String pollUrl = null;
        JSONObject urls = submitData.getJSONObject("urls");
        if (urls != null && StrUtil.isNotBlank(urls.getString("get"))) {
            pollUrl = urls.getString("get");
        } else if (StrUtil.isNotBlank(predictionId)) {
            pollUrl = String.format(PREDICTION_RESULT_URL_TEMPLATE, predictionId);
        }
        if (StrUtil.isBlank(pollUrl)) {
            log.error("{} 无法获取轮询地址: {}", taskLabel, submitRespBody);
            throw new BusinessException(ErrorCode.OPERATION_ERROR, taskLabel + "失败: 缺少 predictionId");
        }

        log.info("{} 异步任务已提交，predictionId={}，开始轮询...", taskLabel, predictionId);
        long deadline = System.currentTimeMillis() + MAX_POLL_WAIT_MS;
        int attempt = 0;

        while (System.currentTimeMillis() < deadline) {
            attempt++;
            try {
                Thread.sleep(POLL_INTERVAL_MS);
            } catch (InterruptedException ie) {
                Thread.currentThread().interrupt();
                throw new BusinessException(ErrorCode.OPERATION_ERROR, taskLabel + "已中断");
            }

            Request pollReq = new Request.Builder()
                    .url(pollUrl)
                    .get()
                    .header("Authorization", "Bearer " + WAVESPEED_API_KEY)
                    .build();

            try (Response pollResp = httpClient.newCall(pollReq).execute()) {
                String pollBody = pollResp.body() != null ? pollResp.body().string() : "";
                if (!pollResp.isSuccessful()) {
                    // 临时网络抖动/5xx 允许继续重试，4xx 直接报错
                    if (pollResp.code() >= 400 && pollResp.code() < 500) {
                        log.error("{} 轮询异常，状态码: {}, 响应: {}", taskLabel, pollResp.code(), pollBody);
                        throw new BusinessException(ErrorCode.OPERATION_ERROR,
                                RelayErrorUtil.fromHttpBody(pollResp.code(), pollBody));
                    }
                    log.warn("{} 第 {} 次轮询收到 HTTP {}，稍后重试", taskLabel, attempt, pollResp.code());
                    continue;
                }

                JSONObject pollJson = JSON.parseObject(pollBody);
                JSONObject pollData = pollJson != null ? pollJson.getJSONObject("data") : null;
                if (pollData == null) {
                    continue;
                }

                String status = pollData.getString("status");
                if ("completed".equalsIgnoreCase(status)) {
                    log.info("{} 异步轮询完成，predictionId={}，轮询次数={}", taskLabel, predictionId, attempt);
                    return JSON.parseObject(pollBody, responseClass);
                }
                if ("failed".equalsIgnoreCase(status)) {
                    String err = StrUtil.blankToDefault(pollData.getString("error"), "未知错误");
                    log.error("{} 异步执行失败：predictionId={}，error={}", taskLabel, predictionId, err);
                    throw new BusinessException(ErrorCode.OPERATION_ERROR, taskLabel + "失败: " + err);
                }
            } catch (IOException e) {
                log.warn("{} 第 {} 次轮询网络异常，将重试: {}", taskLabel, attempt, e.getMessage());
            }
        }

        log.error("{} 异步轮询超时（>{}秒），predictionId={}", taskLabel, MAX_POLL_WAIT_MS / 1000, predictionId);
        throw new BusinessException(ErrorCode.OPERATION_ERROR, taskLabel + "超时（超过 4 分钟），请重试");
    }

    //  ------------------------- 图像超分 seedvr2 ----------------------------
    public SeedVrResponse seedVr(SeedVrReq seedVrReq) {
        return submitAndPoll(RECRAFT_CRISP_UPSCALE_URL, seedVrReq, SeedVrResponse.class, "seedVR2 图像超分增强");
    }

    //  -------------------------  Nanobanana 2(和nanoBanana pro同参数)----------------------------
    public NanoBananaProResponse nanoBanana2ImageEdited(NanoBananaProReq nanoBananaProReq) {
        return submitAndPoll(NANOBANANA_2_URL, nanoBananaProReq, NanoBananaProResponse.class, "nano banana 2 图像编辑");
    }

    //  -------------------------  gpt-image-2 文生图（参数同 GptImage2Req）----------------------------
    public GptImage2Response gptImage2(GptImage2Req gptImage2Req) {
        return submitAndPoll(GPT_IMAGE_2_URL, gptImage2Req, GptImage2Response.class, "gpt-image-2 文生图");
    }

    //  -------------------------  gpt-image-2 编辑（edit）----------------------------
    public GptImage2Response gptImage2Edited(GptImage2Req gptImage2Req) {
        return submitAndPoll(GPT_IMAGE_2_EDIT_URL, gptImage2Req, GptImage2Response.class, "gpt-image-2 edit");
    }


}
