package com.jd.genie.agent.embedding;

import com.alibaba.fastjson.JSON;
import com.alibaba.fastjson.JSONArray;
import com.alibaba.fastjson.JSONObject;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.Data;
import lombok.extern.slf4j.Slf4j;
import okhttp3.Call;
import okhttp3.Callback;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import org.apache.commons.lang3.StringUtils;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;

/**
 * OpenAI 兼容 Embeddings 客户端（对齐 {@link com.jd.genie.agent.llm.LLM} 范式）。
 *
 * <p>通过 {@link Config#getEmbeddingConfig(String)} 按 modelName 加载
 * {@link EmbeddingSettings}，调用 {@code POST {baseUrl}{interfaceUrl}}。
 */
@Slf4j
@Data
public class Embedding {

    private static final MediaType JSON_MEDIA = MediaType.parse("application/json; charset=utf-8");

    private final String model;
    private final String apiKey;
    private final String baseUrl;
    private final String interfaceUrl;
    private final int dimension;
    private final int timeoutSeconds;
    private final Map<String, Object> extParams;
    private final ObjectMapper objectMapper;

    /** 文本 → 向量缓存，降低重复 embedding 成本 */
    private final Map<String, float[]> cache = new ConcurrentHashMap<>();

    private volatile OkHttpClient httpClient;

    /**
     * @param modelName {@code embedding.settings} 中的 key
     */
    public Embedding(String modelName) {
        EmbeddingSettings config = Config.getEmbeddingConfig(modelName);
        this.model = config.getModel();
        this.apiKey = config.getApiKey();
        this.baseUrl = config.getBaseUrl();
        this.interfaceUrl = StringUtils.defaultIfBlank(config.getInterfaceUrl(), "/embeddings");
        this.dimension = config.getDimension() > 0 ? config.getDimension() : 1024;
        this.timeoutSeconds = config.getTimeoutSeconds() > 0 ? config.getTimeoutSeconds() : 30;
        this.extParams = config.getExtParams();
        this.objectMapper = new ObjectMapper();
        log.info("[Embedding] init modelName={} model={} baseUrl={} dimension={}",
                modelName, this.model, this.baseUrl, this.dimension);
    }

    /**
     * 单条文本向量化。
     */
    public float[] embed(String text) {
        if (StringUtils.isBlank(text)) {
            return new float[0];
        }
        String key = text.trim();
        float[] cached = cache.get(key);
        if (cached != null) {
            return cached;
        }
        float[] vector = embedInternal(text);
        if (vector.length > 0) {
            cache.put(key, vector);
        }
        return vector;
    }

    /**
     * 批量向量化（OpenAI 支持 input 数组；失败时逐条降级）。
     */
    public float[][] embedBatch(String[] texts) {
        if (texts == null || texts.length == 0) {
            return new float[0][0];
        }
        List<String> pending = new ArrayList<>();
        List<Integer> pendingIndex = new ArrayList<>();
        float[][] result = new float[texts.length][];

        for (int i = 0; i < texts.length; i++) {
            String text = texts[i];
            if (StringUtils.isBlank(text)) {
                result[i] = new float[0];
                continue;
            }
            String key = text.trim();
            float[] cached = cache.get(key);
            if (cached != null) {
                result[i] = cached;
            } else {
                pending.add(text);
                pendingIndex.add(i);
            }
        }

        if (!pending.isEmpty()) {
            float[][] batchVectors = embedBatchInternal(pending.toArray(new String[0]));
            for (int j = 0; j < pendingIndex.size(); j++) {
                int idx = pendingIndex.get(j);
                float[] vector = j < batchVectors.length ? batchVectors[j] : new float[0];
                result[idx] = vector;
                if (vector.length > 0 && StringUtils.isNotBlank(texts[idx])) {
                    cache.put(texts[idx].trim(), vector);
                }
            }
        }
        return result;
    }

    public int dimension() {
        return dimension;
    }

    public void clearCache() {
        cache.clear();
    }

    int cacheSize() {
        return cache.size();
    }

    private float[] embedInternal(String text) {
        float[][] batch = embedBatchInternal(new String[]{text});
        return batch.length > 0 ? batch[0] : new float[0];
    }

    private float[][] embedBatchInternal(String[] texts) {
        if (StringUtils.isBlank(apiKey)) {
            log.warn("[Embedding] api_key 未配置 model={}，跳过向量化", model);
            float[][] empty = new float[texts.length][];
            for (int i = 0; i < texts.length; i++) {
                empty[i] = new float[0];
            }
            return empty;
        }
        try {
            Map<String, Object> params = buildRequestParams(texts);
            String responseJson = callOpenAI(params).get(timeoutSeconds, TimeUnit.SECONDS);
            return parseEmbeddings(responseJson, texts.length);
        } catch (Exception e) {
            log.warn("[Embedding] embedBatch failed model={}: {}", model, e.getMessage());
            float[][] empty = new float[texts.length][];
            for (int i = 0; i < texts.length; i++) {
                empty[i] = new float[0];
            }
            return empty;
        }
    }

    private Map<String, Object> buildRequestParams(String[] texts) {
        Map<String, Object> params = new HashMap<>();
        params.put("model", model);
        if (texts.length == 1) {
            params.put("input", texts[0]);
        } else {
            params.put("input", texts);
        }
        if (dimension > 0) {
            params.put("dimensions", dimension);
        }
        if (Objects.nonNull(extParams)) {
            params.putAll(extParams);
        }
        return params;
    }

    /**
     * 调用 OpenAI 兼容 Embeddings API（对齐 LLM#callOpenAI）。
     */
    protected CompletableFuture<String> callOpenAI(Map<String, Object> params) {
        CompletableFuture<String> future = new CompletableFuture<>();
        try {
            OkHttpClient client = http();
            String apiEndpoint = baseUrl + interfaceUrl;
            RequestBody body = RequestBody.create(JSON_MEDIA, objectMapper.writeValueAsString(params));
            Request request = new Request.Builder()
                    .url(apiEndpoint)
                    .post(body)
                    .addHeader("Authorization", "Bearer " + apiKey)
                    .addHeader("Content-Type", "application/json")
                    .build();

            client.newCall(request).enqueue(new Callback() {
                @Override
                public void onFailure(Call call, IOException e) {
                    future.completeExceptionally(e);
                }

                @Override
                public void onResponse(Call call, Response response) throws IOException {
                    try (Response resp = response) {
                        String bodyStr = resp.body() != null ? resp.body().string() : "";
                        if (!resp.isSuccessful()) {
                            log.warn("[Embedding] HTTP {} model={} body={}",
                                    resp.code(), model, StringUtils.abbreviate(bodyStr, 300));
                            future.completeExceptionally(new IOException("HTTP " + resp.code()));
                            return;
                        }
                        future.complete(bodyStr);
                    }
                }
            });
        } catch (Exception e) {
            future.completeExceptionally(e);
        }
        return future;
    }

    private float[][] parseEmbeddings(String responseJson, int expectedSize) {
        float[][] result = new float[expectedSize][];
        for (int i = 0; i < expectedSize; i++) {
            result[i] = new float[0];
        }
        if (StringUtils.isBlank(responseJson)) {
            return result;
        }
        JSONObject json = JSON.parseObject(responseJson);
        JSONArray data = json.getJSONArray("data");
        if (data == null || data.isEmpty()) {
            log.warn("[Embedding] 响应无 data: {}", StringUtils.abbreviate(responseJson, 300));
            return result;
        }
        for (int i = 0; i < data.size(); i++) {
            JSONObject item = data.getJSONObject(i);
            if (item == null) {
                continue;
            }
            int index = item.containsKey("index") ? item.getIntValue("index") : i;
            if (index < 0 || index >= expectedSize) {
                index = i;
            }
            JSONArray embedding = item.getJSONArray("embedding");
            if (embedding == null || embedding.isEmpty()) {
                continue;
            }
            float[] vector = new float[embedding.size()];
            for (int j = 0; j < embedding.size(); j++) {
                vector[j] = embedding.getFloatValue(j);
            }
            result[index] = vector;
        }
        return result;
    }

    private OkHttpClient http() {
        OkHttpClient c = httpClient;
        if (c == null) {
            synchronized (this) {
                if (httpClient == null) {
                    httpClient = new OkHttpClient.Builder()
                            .connectTimeout(10, TimeUnit.SECONDS)
                            .readTimeout(timeoutSeconds, TimeUnit.SECONDS)
                            .writeTimeout(10, TimeUnit.SECONDS)
                            .build();
                }
                c = httpClient;
            }
        }
        return c;
    }
}
