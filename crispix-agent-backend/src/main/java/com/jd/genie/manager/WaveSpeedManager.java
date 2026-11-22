package com.jd.genie.manager;

import cn.hutool.core.util.StrUtil;
import com.alibaba.fastjson.JSON;
import com.alibaba.fastjson.JSONObject;
import com.jd.genie.common.ErrorCode;
import com.jd.genie.exception.BesinessException;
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


    // waveSpeed API Base URL
    private static final String WAVESPEED_API_BASE_URL = "https://api.wavespeed.ai/api/v3";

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
     * 统一封装请求体：在原有参数基础上注入 enable_base64_output、enable_sync_mode，本类所有接口共用
     */
    private String buildRequestBody(Object req) {
        JSONObject obj = JSON.parseObject(JSON.toJSONString(req));
        obj.put("enable_base64_output", false);
        obj.put("enable_sync_mode", true);
        return obj.toJSONString();
    }

    //  ------------------------- 图像超分 seedvr2 ----------------------------
    public SeedVrResponse seedVr(SeedVrReq seedVrReq) {
        String requestBody = buildRequestBody(seedVrReq);
        RequestBody body = RequestBody.create(
                MediaType.parse("application/json; charset=utf-8"),
                requestBody
        );

        Request request = new Request.Builder()
                .url(RECRAFT_CRISP_UPSCALE_URL)
                .post(body)
                .header("Authorization", "Bearer " + WAVESPEED_API_KEY)
                .header("Content-Type", "application/json")
                .build();

        try (Response response = httpClient.newCall(request).execute()) {
            if (!response.isSuccessful()) {
                String errorBody = response.body() != null ? response.body().string() : "";
                log.error("请求异常，状态码: {}, 响应: {}", response.code(), errorBody);
                throw new BesinessException(ErrorCode.OPERATION_ERROR, RelayErrorUtil.fromHttpBody(response.code(), errorBody));
            }

            String responseBody = response.body() != null ? response.body().string() : "";
            SeedVrResponse result = JSON.parseObject(responseBody, SeedVrResponse.class);
            String errMsg = 
                result == null ? "响应为空" :
                result.getData() != null && result.getData().getError() != null && !result.getData().getError().isEmpty()
                    ? result.getData().getError()
                    : "code=" + result.getCode();

            if (result == null || !result.isSuccess()) {
                log.error("seedVR2 图像超分失败：{}", errMsg);
                throw new BesinessException(ErrorCode.OPERATION_ERROR, "seedVR2 图像超分增强失败: " + errMsg);
            }
            return result;
        } catch (IOException e) {
            log.error("seedVR2 图像超分网络请求异常", e);
            throw new BesinessException(ErrorCode.OPERATION_ERROR, "seedVR2 图像超分增强失败: " + e.getMessage());
        }
    }
    //  -------------------------  Nanobanana 2(和nanoBanana pro同参数)----------------------------
    public NanoBananaProResponse nanoBanana2ImageEdited(NanoBananaProReq nanoBananaProReq) {
        String requestBody = buildRequestBody(nanoBananaProReq);
        RequestBody body = RequestBody.create(
                MediaType.parse("application/json; charset=utf-8"),
                requestBody
        );
        Request request = new Request.Builder()
                .url(NANOBANANA_2_URL)
                .post(body)
                .header("Authorization", "Bearer " + WAVESPEED_API_KEY)
                .header("Content-Type", "application/json")
                .build();

        try (Response response = httpClient.newCall(request).execute()) {
            if (!response.isSuccessful()) {
                String errorBody = response.body() != null ? response.body().string() : "";
                log.error("nanobanana Pro图像编辑请求异常，状态码: {}, 响应: {}", response.code(), errorBody);
                throw new BesinessException(ErrorCode.OPERATION_ERROR, RelayErrorUtil.fromHttpBody(response.code(), errorBody));
            }

            String responseBody = response.body() != null ? response.body().string() : "";
            NanoBananaProResponse result = JSON.parseObject(responseBody, NanoBananaProResponse.class);
            String errMsg = result == null ? "响应为空" : result.getData() != null && result.getData().getError() != null && !result.getData().getError().isEmpty()
                    ? result.getData().getError()
                    : "code=" + result.getCode();

            if (result == null || !result.isSuccess()) {
                log.error("nano banana 2 图像编辑失败：{}", errMsg);
                throw new BesinessException(ErrorCode.OPERATION_ERROR, "nano banana 2 图像编辑失败: " + errMsg);
            }
            return result;
        } catch (IOException e) {
            log.error("网络请求异常", e);
            throw new BesinessException(ErrorCode.OPERATION_ERROR, "nanobanana Pro图像编辑失败: " + e.getMessage());
        }
    }

    //  -------------------------  gpt-image-2 文生图（参数同 GptImage2Req）----------------------------
    public GptImage2Response gptImage2(GptImage2Req gptImage2Req) {
        String requestBody = buildRequestBody(gptImage2Req);
        RequestBody body = RequestBody.create(
                MediaType.parse("application/json; charset=utf-8"),
                requestBody
        );
        Request request = new Request.Builder()
                .url(GPT_IMAGE_2_URL)
                .post(body)
                .header("Authorization", "Bearer " + WAVESPEED_API_KEY)
                .header("Content-Type", "application/json")
                .build();

        try (Response response = httpClient.newCall(request).execute()) {
            if (!response.isSuccessful()) {
                String errorBody = response.body() != null ? response.body().string() : "";
                log.error("gpt-image-2 文生图请求异常，状态码: {}, 响应: {}", response.code(), errorBody);
                throw new BesinessException(ErrorCode.OPERATION_ERROR, RelayErrorUtil.fromHttpBody(response.code(), errorBody));
            }

            String responseBody = response.body() != null ? response.body().string() : "";
            GptImage2Response result = JSON.parseObject(responseBody, GptImage2Response.class);
            String errMsg = result == null ? "响应为空" : result.getData() != null && result.getData().getError() != null && !result.getData().getError().isEmpty()
                    ? result.getData().getError()
                    : "code=" + result.getCode();

            if (result == null || !result.isSuccess()) {
                log.error("gpt-image-2 文生图失败：{}", errMsg);
                throw new BesinessException(ErrorCode.OPERATION_ERROR, "gpt-image-2 文生图失败: " + errMsg);
            }
            return result;
        } catch (IOException e) {
            log.error("gpt-image-2 文生图网络请求异常", e);
            throw new BesinessException(ErrorCode.OPERATION_ERROR, "gpt-image-2 文生图失败: " + e.getMessage());
        }
    }

    //  -------------------------  gpt-image-2 编辑（edit）----------------------------
    public GptImage2Response gptImage2Edited(GptImage2Req gptImage2Req) {
        String requestBody = buildRequestBody(gptImage2Req);
        RequestBody body = RequestBody.create(
                MediaType.parse("application/json; charset=utf-8"),
                requestBody
        );
        Request request = new Request.Builder()
                .url(GPT_IMAGE_2_EDIT_URL)
                .post(body)
                .header("Authorization", "Bearer " + WAVESPEED_API_KEY)
                .header("Content-Type", "application/json")
                .build();

        try (Response response = httpClient.newCall(request).execute()) {
            if (!response.isSuccessful()) {
                String errorBody = response.body() != null ? response.body().string() : "";
                log.error("gpt-image-2 edit 请求异常，状态码: {}, 响应: {}", response.code(), errorBody);
                throw new BesinessException(ErrorCode.OPERATION_ERROR, RelayErrorUtil.fromHttpBody(response.code(), errorBody));
            }

            String responseBody = response.body() != null ? response.body().string() : "";
            GptImage2Response result = JSON.parseObject(responseBody, GptImage2Response.class);
            String errMsg = result == null ? "响应为空" : result.getData() != null && result.getData().getError() != null && !result.getData().getError().isEmpty()
                    ? result.getData().getError()
                    : "code=" + result.getCode();

            if (result == null || !result.isSuccess()) {
                log.error("gpt-image-2 edit 失败：{}", errMsg);
                throw new BesinessException(ErrorCode.OPERATION_ERROR, "gpt-image-2 edit 失败: " + errMsg);
            }
            return result;
        } catch (IOException e) {
            log.error("gpt-image-2 edit 网络请求异常", e);
            throw new BesinessException(ErrorCode.OPERATION_ERROR, "gpt-image-2 edit 失败: " + e.getMessage());
        }
    }


}
