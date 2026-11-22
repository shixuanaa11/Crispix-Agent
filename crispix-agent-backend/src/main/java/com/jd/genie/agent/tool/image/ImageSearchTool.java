package com.jd.genie.agent.tool.image;

import com.alibaba.fastjson.JSON;
import com.jd.genie.agent.agent.AgentContext;
import com.jd.genie.agent.dto.tool.search.SearchRequest;
import com.jd.genie.agent.dto.tool.search.SearchResponse;
import com.jd.genie.agent.dto.tool.search.SearchResultItem;
import com.jd.genie.agent.tool.BaseTool;
import com.jd.genie.agent.util.SpringContextHolder;
import com.jd.genie.config.GenieConfig;
import lombok.Data;
import lombok.extern.slf4j.Slf4j;
import okhttp3.*;

import java.util.*;
import java.util.concurrent.TimeUnit;

@Slf4j
@Data
public class ImageSearchTool implements BaseTool {

    private AgentContext agentContext;

    @Override
    public String getName() {
        return "image_search";
    }

    @Override
    public String getDescription() {
        return "这是一个图片搜索工具，支持从互联网上搜索图片返回。支持两种模式：\n"
                + "1. 以图搜图：上传一张图片，搜索视觉相似的图片\n"
                + "2. 文搜图：根据文字描述搜索互联网图片";
    }

    @Override
    public Map<String, Object> toParams() {
        Map<String, Object> imageUrlParam = new HashMap<>();
        imageUrlParam.put("type", "string");
        imageUrlParam.put("description", "以图搜图模式：图片的公网 URL，与 query 互斥");

        Map<String, Object> queryParam = new HashMap<>();
        queryParam.put("type", "string");
        queryParam.put("description", "文搜图模式：搜索描述文本，例如 '适合做 PPT 封面的科技感背景图'，与 image_url 互斥");

        Map<String, Object> descriptionParam = new HashMap<>();
        descriptionParam.put("type", "string");
        descriptionParam.put("description", "以图搜图模式：可选，对图片的文字描述，辅助搜索更精准");

        Map<String, Object> maxResultsParam = new HashMap<>();
        maxResultsParam.put("type", "integer");
        maxResultsParam.put("description", "文搜图模式：返回结果数量，默认 5，范围 1-10");

        Map<String, Object> properties = new HashMap<>();
        properties.put("image_url", imageUrlParam);
        properties.put("query", queryParam);
        properties.put("description", descriptionParam);
        properties.put("max_results", maxResultsParam);

        Map<String, Object> parameters = new HashMap<>();
        parameters.put("type", "object");
        parameters.put("properties", properties);

        return parameters;
    }

    @Override
    public Object execute(Object input) {
        try {
            Map<String, Object> params = (Map<String, Object>) input;
            String imageUrl = (String) params.get("image_url");
            String query = (String) params.get("query");
            String description = (String) params.get("description");

            GenieConfig genieConfig = SpringContextHolder.getApplicationContext().getBean(GenieConfig.class);
            String baseUrl = genieConfig.getCrispixToolUrl();

            OkHttpClient client = new OkHttpClient.Builder()
                    .connectTimeout(10, TimeUnit.SECONDS)
                    .readTimeout(60, TimeUnit.SECONDS)
                    .callTimeout(60, TimeUnit.SECONDS)
                    .build();

            String endpoint;
            SearchRequest request;

            if (imageUrl != null && !imageUrl.isEmpty()) {
                endpoint = "/api/v1/search/image";
                request = SearchRequest.builder()
                        .imageUrl(imageUrl)
                        .description(description != null ? description : "")
                        .build();
            } else if (query != null && !query.isEmpty()) {
                endpoint = "/api/v1/search/text-to-image";
                int maxResults = params.containsKey("max_results")
                        ? ((Number) params.get("max_results")).intValue() : 5;
                request = SearchRequest.builder().query(query).maxResults(maxResults).build();
            } else {
                return "图片搜索失败: 必须提供 image_url 或 query";
            }

            RequestBody body = RequestBody.create(
                    MediaType.parse("application/json"), JSON.toJSONString(request));

            Request httpRequest = new Request.Builder()
                    .url(baseUrl + endpoint).post(body).build();

            try (Response response = client.newCall(httpRequest).execute()) {
                if (!response.isSuccessful() || response.body() == null) {
                    return "图片搜索失败: HTTP " + response.code();
                }

                SearchResponse searchResponse = JSON.parseObject(
                        response.body().string(), SearchResponse.class);

                List<SearchResultItem> results = searchResponse.getResults();
                if (results == null || results.isEmpty()) {
                    return "图片搜索结果为空。";
                }

                StringBuilder sb = new StringBuilder();
                sb.append("图片搜索结果:\n\n");
                for (int i = 0; i < results.size(); i++) {
                    SearchResultItem r = results.get(i);
                    sb.append("[").append(i + 1).append("] ").append(r.getTitle()).append("\n");
                    sb.append("    URL: ").append(r.getUrl()).append("\n");
                    if (r.getSnippet() != null && !r.getSnippet().isEmpty()) {
                        sb.append("    描述: ").append(r.getSnippet()).append("\n");
                    }
                    sb.append("\n");
                }
                if (searchResponse.getModelReply() != null && !searchResponse.getModelReply().isEmpty()) {
                    sb.append("推荐: ").append(searchResponse.getModelReply()).append("\n");
                }
                return sb.toString();
            }
        } catch (Exception e) {
            log.error("{} image_search error", agentContext.getRequestId(), e);
            return "图片搜索异常: " + e.getMessage();
        }
    }
}