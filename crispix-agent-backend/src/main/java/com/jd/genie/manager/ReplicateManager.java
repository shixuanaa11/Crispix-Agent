package com.jd.genie.manager;

import cn.hutool.core.util.StrUtil;
import com.alibaba.fastjson.JSON;
import com.alibaba.fastjson.JSONObject;
import com.jd.genie.common.ErrorCode;
import com.jd.genie.exception.BusinessException;
import com.jd.genie.model.req.replicate.*;
import com.jd.genie.agent.util.RelayErrorUtil;
import com.jd.genie.model.response.replicate.*;
import jakarta.annotation.PostConstruct;
import lombok.extern.slf4j.Slf4j;
import okhttp3.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;


import java.io.IOException;
import java.util.concurrent.TimeUnit;


/**
 * crispix tool 工具箱功能主要实现
 * replicate平台api实现类
 */
@Component
@Slf4j
public class ReplicateManager {

        //  Replicate API Token
        @Value("${replicate.token}")
        private String REPLICATE_API_TOKEN;

        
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

        // Replicate API Base URL
        private static final String REPLICATE_API_BASE_URL = "https://api.replicate.com/v1";

        // 图像清晰度增强接口1 recraft-crisp-upscale
         private static final String RECRAFT_CRISP_UPSCALE_URL =
            REPLICATE_API_BASE_URL + "/models/recraft-ai/recraft-crisp-upscale/predictions";


         // qwen图像分层 qwen-image-layered
         private static final String QWEN_IMAGE_LAYERED_URL =
                 REPLICATE_API_BASE_URL + "/models/qwen/qwen-image-layered/predictions";

         // 即梦4.5 seedDream4.5
         private static final String SEEDDREAM4_5_URL =
                 REPLICATE_API_BASE_URL + "/models/bytedance/seedream-4.5/predictions";

         // 即梦5.0 pro seedDream 5 pro
         private static final String SEEDDREAM5_URL = REPLICATE_API_BASE_URL + "/models/bytedance/seedream-5-pro/predictions";

         // 图像编辑 nanobanana-pro
         private static final String NANOBANANA_PRO_URL =
                 REPLICATE_API_BASE_URL + "/models/google/nano-banana-pro/predictions";

        // 图像编辑 nanobanana-2
         private static final String NANOBANANA_2_URL =
            REPLICATE_API_BASE_URL + "/models/google/nano-banana-2/predictions";




    //  ------------------------- 图像清晰度增强接口 recraft-crisp-upscale ----------------------------
        public RecraftCrispUpscaleResponse recraftCrispUpscale(RecraftCrispUpscaleReq recraftCrispUpscaleReq) {
        String requestBody = JSON.toJSONString(recraftCrispUpscaleReq);
        RequestBody body = RequestBody.create(
                MediaType.parse("application/json; charset=utf-8"),
                requestBody
        );
        
        Request request = new Request.Builder()
                .url(RECRAFT_CRISP_UPSCALE_URL)
                .post(body)
                .header("Authorization", "Bearer " + REPLICATE_API_TOKEN)
                .header("Content-Type", "application/json")
                .header("Prefer", "wait")
                .build();

        try (Response response = httpClient.newCall(request).execute()) {
            if (!response.isSuccessful()) {
                String errorBody = response.body() != null ? response.body().string() : "";
                log.error("请求异常，状态码: {}, 响应: {}", response.code(), errorBody);
                throw new BusinessException(ErrorCode.OPERATION_ERROR, RelayErrorUtil.fromHttpBody(response.code(), errorBody));
            }
            
            String responseBody = response.body() != null ? response.body().string() : "";
            responseBody = awaitPredictionIfNeeded(responseBody, "图像超分增强");
            RecraftCrispUpscaleResponse result = JSON.parseObject(responseBody, RecraftCrispUpscaleResponse.class);
            if (result == null || StrUtil.isNotBlank(result.getCode()) || StrUtil.isNotBlank(result.getError())
                    || "failed".equalsIgnoreCase(result.getStatus())) {
                String err = result == null ? "响应为空"
                        : RelayErrorUtil.fromReplicateFields(result.getError(), result.getCode(), result.getStatus());
                log.error("AI图像清晰度增强失败：{}", err);
                throw new BusinessException(ErrorCode.OPERATION_ERROR, err);
            }
            return result;
        } catch (IOException e) {
            log.error("网络请求异常", e);
            throw new BusinessException(ErrorCode.OPERATION_ERROR, "图像超分增强失败: " + e.getMessage());
        }
    }


    //  ------------------------- QWEN 图像分层 qwen_image_layered ----------------------------
    // todo：5.0 pro接入中ing...
    public QwenLayeredResponse qwenImageLayered(QwenLayeredReq qwenLayeredReq) {
        String requestBody = JSON.toJSONString(qwenLayeredReq);
        RequestBody body = RequestBody.create(
                MediaType.parse("application/json; charset=utf-8"),
                requestBody
        );
        
        Request request = new Request.Builder()
                .url(QWEN_IMAGE_LAYERED_URL)
                .post(body)
                .header("Authorization", "Bearer " + REPLICATE_API_TOKEN)
                .header("Content-Type", "application/json")
                .header("Prefer", "wait")
                .build();

        try (Response response = httpClient.newCall(request).execute()) {
            if (!response.isSuccessful()) {
                String errorBody = response.body() != null ? response.body().string() : "";
                log.error("图像分层失败请求异常，状态码: {}, 响应: {}", response.code(), errorBody);
                throw new BusinessException(ErrorCode.OPERATION_ERROR, RelayErrorUtil.fromHttpBody(response.code(), errorBody));
            }
            
            String responseBody = response.body() != null ? response.body().string() : "";
            responseBody = awaitPredictionIfNeeded(responseBody, "图像分层");
            QwenLayeredResponse result = JSON.parseObject(responseBody, QwenLayeredResponse.class);
            if (result == null || StrUtil.isNotBlank(result.getCode()) || StrUtil.isNotBlank(result.getError())
                    || "failed".equalsIgnoreCase(result.getStatus())) {
                String err = result == null ? "响应为空"
                        : RelayErrorUtil.fromReplicateFields(result.getError(), result.getCode(), result.getStatus());
                log.error("图像分层失败：{}", err);
                throw new BusinessException(ErrorCode.OPERATION_ERROR, err);
            }
            return result;
        } catch (IOException e) {
            log.error("网络请求异常", e);
            throw new BusinessException(ErrorCode.OPERATION_ERROR, "图像分层失败: " + e.getMessage());
        }
    }

        //  -------------------------  即梦4.5 SeedDream 4.5 ----------------------------
        public SeedDreamResponse seedDreamImageEdited(SeedDreamReq seedDreamReq) {
            String requestBody = JSON.toJSONString(seedDreamReq);
            RequestBody body = RequestBody.create(
                    MediaType.parse("application/json; charset=utf-8"),
                    requestBody
            );

            Request request = new Request.Builder()
                    .url(SEEDDREAM4_5_URL)
                    .post(body)
                    .header("Authorization", "Bearer " + REPLICATE_API_TOKEN)
                    .header("Content-Type", "application/json")
                    .header("Prefer", "wait")
                    .build();

            try (Response response = httpClient.newCall(request).execute()) {
                if (!response.isSuccessful()) {
                    String errorBody = response.body() != null ? response.body().string() : "";
                    log.error("即梦4.5图像编辑请求异常，状态码: {}, 响应: {}", response.code(), errorBody);
                    throw new BusinessException(ErrorCode.OPERATION_ERROR, RelayErrorUtil.fromHttpBody(response.code(), errorBody));
                }

                String responseBody = response.body() != null ? response.body().string() : "";
                responseBody = awaitPredictionIfNeeded(responseBody, "即梦4.5图像编辑");
                SeedDreamResponse result = JSON.parseObject(responseBody, SeedDreamResponse.class);
                if (result == null || StrUtil.isNotBlank(result.getCode()) || StrUtil.isNotBlank(result.getError())
                        || "failed".equalsIgnoreCase(result.getStatus())) {
                    String err = result == null ? "响应为空"
                            : RelayErrorUtil.fromReplicate(result);
                    log.error("即梦4.5图像编辑失败：{}", err);
                    throw new BusinessException(ErrorCode.OPERATION_ERROR, err);
                }
                return result;
            } catch (IOException e) {
                log.error("网络请求异常", e);
                throw new BusinessException(ErrorCode.OPERATION_ERROR, "即梦4.5图像编辑失败: " + e.getMessage());
            }
        }

    //  -------------------------  即梦5.0 pro SeedDream 5.0 pro ----------------------------
    public SeedDreamResponse seedDream5ImageEdited(SeedDreamReq seedDreamReq) {
        String requestBody = JSON.toJSONString(seedDreamReq);
        RequestBody body = RequestBody.create(
                MediaType.parse("application/json; charset=utf-8"),
                requestBody
        );

        Request request = new Request.Builder()
                .url(SEEDDREAM5_URL)
                .post(body)
                .header("Authorization", "Bearer " + REPLICATE_API_TOKEN)
                .header("Content-Type", "application/json")
                .header("Prefer", "wait")
                .build();

        try (Response response = httpClient.newCall(request).execute()) {
            if (!response.isSuccessful()) {
                String errorBody = response.body() != null ? response.body().string() : "";
                log.error("即梦4.5图像编辑请求异常，状态码: {}, 响应: {}", response.code(), errorBody);
                throw new BusinessException(ErrorCode.OPERATION_ERROR, RelayErrorUtil.fromHttpBody(response.code(), errorBody));
            }

            String responseBody = response.body() != null ? response.body().string() : "";
            responseBody = awaitPredictionIfNeeded(responseBody, "即梦5.0图像编辑");
            SeedDreamResponse result = JSON.parseObject(responseBody, SeedDreamResponse.class);
            if (result == null || StrUtil.isNotBlank(result.getCode()) || StrUtil.isNotBlank(result.getError())
                    || "failed".equalsIgnoreCase(result.getStatus())) {
                String err = result == null ? "响应为空"
                        : RelayErrorUtil.fromReplicate(result);
                log.error("即梦4.5图像编辑失败：{}", err);
                throw new BusinessException(ErrorCode.OPERATION_ERROR, err);
            }
            return result;
        } catch (IOException e) {
            log.error("网络请求异常", e);
            throw new BusinessException(ErrorCode.OPERATION_ERROR, "即梦4.5图像编辑失败: " + e.getMessage());
        }
    }

       //  -------------------------  Nanobanana pro ----------------------------
       public NanoBananaProResponse nanoBananaProImageEdited(NanoBananaProReq nanoBananaProReq) {
           String requestBody = JSON.toJSONString(nanoBananaProReq);
           RequestBody body = RequestBody.create(
                   MediaType.parse("application/json; charset=utf-8"),
                   requestBody
           );

           Request request = new Request.Builder()
                   .url(NANOBANANA_PRO_URL)
                   .post(body)
                   .header("Authorization", "Bearer " + REPLICATE_API_TOKEN)
                   .header("Content-Type", "application/json")
                   .header("Prefer", "wait")
                   .build();

           try (Response response = httpClient.newCall(request).execute()) {
               if (!response.isSuccessful()) {
                   String errorBody = response.body() != null ? response.body().string() : "";
                   log.error("nanobanana Pro图像编辑请求异常，状态码: {}, 响应: {}", response.code(), errorBody);
                   throw new BusinessException(ErrorCode.OPERATION_ERROR, RelayErrorUtil.fromHttpBody(response.code(), errorBody));
               }

               String responseBody = response.body() != null ? response.body().string() : "";
               responseBody = awaitPredictionIfNeeded(responseBody, "nanobanana Pro图像编辑");
               NanoBananaProResponse result = JSON.parseObject(responseBody, NanoBananaProResponse.class);
               if (result == null || StrUtil.isNotBlank(result.getCode()) || StrUtil.isNotBlank(result.getError())
                       || "failed".equalsIgnoreCase(result.getStatus())) {
                   String err = result == null ? "响应为空" : RelayErrorUtil.fromReplicate(result);
                   log.error("nanobanana Pro图像编辑失败：{}", err);
                   throw new BusinessException(ErrorCode.OPERATION_ERROR, err);
               }
               return result;
           } catch (IOException e) {
               log.error("网络请求异常", e);
               throw new BusinessException(ErrorCode.OPERATION_ERROR, "nanobanana Pro图像编辑失败: " + e.getMessage());
           }
       }

    //  -------------------------  Nanobanana 2 ----------------------------
    public NanoBananaProResponse nanoBanana2ImageEdited(NanoBanana2Req nanoBanana2Req) {
        String requestBody = JSON.toJSONString(nanoBanana2Req);
        RequestBody body = RequestBody.create(
                MediaType.parse("application/json; charset=utf-8"),
                requestBody
        );

        Request request = new Request.Builder()
                .url(NANOBANANA_2_URL)
                .post(body)
                .header("Authorization", "Bearer " + REPLICATE_API_TOKEN)
                .header("Content-Type", "application/json")
                .header("Prefer", "wait")
                .build();

        try (Response response = httpClient.newCall(request).execute()) {
            if (!response.isSuccessful()) {
                String errorBody = response.body() != null ? response.body().string() : "";
                log.error("nanobanana Pro图像编辑请求异常，状态码: {}, 响应: {}", response.code(), errorBody);
                throw new BusinessException(ErrorCode.OPERATION_ERROR, RelayErrorUtil.fromHttpBody(response.code(), errorBody));
            }

            String responseBody = response.body() != null ? response.body().string() : "";
            responseBody = awaitPredictionIfNeeded(responseBody, "nanobanana2 图像编辑");
            NanoBananaProResponse result = JSON.parseObject(responseBody, NanoBananaProResponse.class);
            if (result == null || StrUtil.isNotBlank(result.getCode()) || StrUtil.isNotBlank(result.getError())
                    || "failed".equalsIgnoreCase(result.getStatus())) {
                String err = result == null ? "响应为空" : RelayErrorUtil.fromReplicate(result);
                log.error("nanobanana2 图像编辑失败：{}", err);
                throw new BusinessException(ErrorCode.OPERATION_ERROR, err);
            }
            return result;
        } catch (IOException e) {
            log.error("网络请求异常", e);
            throw new BusinessException(ErrorCode.OPERATION_ERROR, "nanobanana Pro图像编辑失败: " + e.getMessage());
        }
    }

    /**
     * Replicate Prefer: wait 最多等待 60s；若模型冷启动或大图耗时更长，接口会返回 starting/processing 状态。
     * 此方法负责轮询 prediction 状态直至终态（succeeded/failed/canceled）或超时，避免直接返回空 output。
     */
    private String awaitPredictionIfNeeded(String initialBody, String actionName) throws IOException {
        if (StrUtil.isBlank(initialBody)) {
            return initialBody;
        }
        JSONObject obj = JSON.parseObject(initialBody);
        if (obj == null) {
            return initialBody;
        }
        String status = obj.getString("status");
        if (!"starting".equalsIgnoreCase(status) && !"processing".equalsIgnoreCase(status)) {
            return initialBody;
        }

        String pollUrl = null;
        JSONObject urls = obj.getJSONObject("urls");
        if (urls != null) {
            pollUrl = urls.getString("get");
        }
        if (StrUtil.isBlank(pollUrl) && StrUtil.isNotBlank(obj.getString("id"))) {
            pollUrl = REPLICATE_API_BASE_URL + "/predictions/" + obj.getString("id");
        }
        if (StrUtil.isBlank(pollUrl)) {
            log.warn("{} 返回未完成状态 {} 但缺少轮询地址", actionName, status);
            return initialBody;
        }

        log.info("{} 进入 Replicate 异步轮询: status={}, pollUrl={}", actionName, status, pollUrl);
        final int maxPolls = 60; // 60 * 3s = 180s
        String currentBody = initialBody;
        for (int i = 0; i < maxPolls; i++) {
            try {
                Thread.sleep(3000L);
            } catch (InterruptedException ie) {
                Thread.currentThread().interrupt();
                throw new BusinessException(ErrorCode.OPERATION_ERROR, actionName + "被中断");
            }
            Request pollReq = new Request.Builder()
                    .url(pollUrl)
                    .get()
                    .header("Authorization", "Bearer " + REPLICATE_API_TOKEN)
                    .build();
            try (Response pollResp = httpClient.newCall(pollReq).execute()) {
                if (!pollResp.isSuccessful()) {
                    String errBody = pollResp.body() != null ? pollResp.body().string() : "";
                    log.error("{} 轮询异常，状态码: {}, 响应: {}", actionName, pollResp.code(), errBody);
                    throw new BusinessException(ErrorCode.OPERATION_ERROR, RelayErrorUtil.fromHttpBody(pollResp.code(), errBody));
                }
                currentBody = pollResp.body() != null ? pollResp.body().string() : "";
                JSONObject pollObj = JSON.parseObject(currentBody);
                if (pollObj == null) {
                    continue;
                }
                status = pollObj.getString("status");
                if ("succeeded".equalsIgnoreCase(status) || "failed".equalsIgnoreCase(status) || "canceled".equalsIgnoreCase(status)) {
                    log.info("{} Replicate 轮询结束: status={}, polls={}", actionName, status, i + 1);
                    if ("canceled".equalsIgnoreCase(status)) {
                        throw new BusinessException(ErrorCode.OPERATION_ERROR, actionName + "任务已取消");
                    }
                    return currentBody;
                }
            }
        }
        throw new BusinessException(ErrorCode.OPERATION_ERROR, actionName + "处理超时，请稍后重试");
    }

}
