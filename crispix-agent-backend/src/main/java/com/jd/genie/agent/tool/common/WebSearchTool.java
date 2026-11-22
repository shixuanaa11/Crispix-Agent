package com.jd.genie.agent.tool.common;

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
public class WebSearchTool implements BaseTool {

    private AgentContext agentContext;

    @Override
    public String getName() {
        return "web_search";
    }

    @Override
    public String getDescription() {
        return "这是一个联网搜索工具，可以在互联网文本搜索工具。根据关键词搜索网页，返回标题、URL 和摘要。"
                + "适用于查询最新资讯、事实核查、资料检索等场景。";
    }

    @Override
    public Map<String, Object> toParams() {
        Map<String, Object> queryParam = new HashMap<>();
        queryParam.put("type", "string");
        queryParam.put("description", "搜索关键词，建议使用精炼的查询语句，例如 'Python 3.12 新特性'");

        Map<String, Object> maxResultsParam = new HashMap<>();
        maxResultsParam.put("type", "integer");
        maxResultsParam.put("description", "返回结果数量，默认 5，范围 1-10");

        Map<String, Object> properties = new HashMap<>();
        properties.put("query", queryParam);
        properties.put("max_results", maxResultsParam);

        Map<String, Object> parameters = new HashMap<>();
        parameters.put("type", "object");
        parameters.put("properties", properties);
        parameters.put("required", Collections.singletonList("query"));

        return parameters;
    }

    @Override
    public Object execute(Object input) {
        try {
            Map<String, Object> params = (Map<String, Object>) input;
            String query = (String) params.get("query");
            int maxResults = params.containsKey("max_results")
                    ? ((Number) params.get("max_results")).intValue() : 5;

            log.info("{} web_search start, query={}", agentContext.getRequestId(), query);

            GenieConfig genieConfig = SpringContextHolder.getApplicationContext().getBean(GenieConfig.class);
            String baseUrl = genieConfig.getCrispixToolUrl();

            OkHttpClient client = new OkHttpClient.Builder()
                    .connectTimeout(10, TimeUnit.SECONDS)
                    .readTimeout(120, TimeUnit.SECONDS)
                    .callTimeout(120, TimeUnit.SECONDS)
                    .build();

            SearchRequest request = SearchRequest.builder()
                    .query(query).maxResults(maxResults).build();

            RequestBody body = RequestBody.create(
                    MediaType.parse("application/json"), JSON.toJSONString(request));

            Request httpRequest = new Request.Builder()
                    .url(baseUrl + "/api/v1/search/web").post(body).build();

            try (Response response = client.newCall(httpRequest).execute()) {
                if (!response.isSuccessful() || response.body() == null) {
                    return "搜索失败: HTTP " + response.code();
                }

                SearchResponse searchResponse = JSON.parseObject(
                        response.body().string(), SearchResponse.class);

                List<SearchResultItem> results = searchResponse.getResults();
                if (results == null || results.isEmpty()) {
                    return "搜索结果为空，未找到与 '" + query + "' 相关的内容。";
                }

                StringBuilder sb = new StringBuilder();
                sb.append("搜索结果:\n\n");
                for (int i = 0; i < results.size(); i++) {
                    SearchResultItem r = results.get(i);
                    String snippet = r.getSnippet();
                    if (snippet != null && snippet.length() > 500) {
                        snippet = snippet.substring(0, 500) + "...";
                    }
                    sb.append("[").append(i + 1).append("] ").append(r.getTitle()).append("\n");
                    sb.append("    URL: ").append(r.getUrl()).append("\n");
                    sb.append("    摘要: ").append(snippet != null ? snippet : "无").append("\n\n");
                }

                log.info("{} web_search done, resultCount={}", agentContext.getRequestId(), results.size());
                return sb.toString();
            }
        } catch (Exception e) {
            log.error("{} web_search error", agentContext.getRequestId(), e);
            return "搜索执行异常: " + e.getMessage();
        }
    }
}