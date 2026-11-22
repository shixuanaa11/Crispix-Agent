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
public class WebFetchTool implements BaseTool {

    private AgentContext agentContext;

    @Override
    public String getName() {
        return "web_fetch";
    }

    @Override
    public String getDescription() {
        return "这是一个网页抓取工具，网页内容抓取工具。获取指定 URL 的网页正文内容，支持三种模式：\n"
                + "- markdown: 抓取网页 Markdown 正文\n"
                + "- branding: 提取品牌设计参数（颜色、字体等）\n"
                + "- brief: 抓取网页摘要\n"
                + "适用于阅读网页全文、提取品牌信息、获取文章摘要等场景。";
    }

    @Override
    public Map<String, Object> toParams() {
        Map<String, Object> urlParam = new HashMap<>();
        urlParam.put("type", "string");
        urlParam.put("description", "目标网页 URL");

        Map<String, Object> modeParam = new HashMap<>();
        modeParam.put("type", "string");
        modeParam.put("enum", Arrays.asList("markdown", "branding", "brief"));
        modeParam.put("description", "抓取模式：markdown=正文, branding=品牌参数, brief=摘要");

        Map<String, Object> properties = new HashMap<>();
        properties.put("url", urlParam);
        properties.put("mode", modeParam);

        Map<String, Object> parameters = new HashMap<>();
        parameters.put("type", "object");
        parameters.put("properties", properties);
        parameters.put("required", Collections.singletonList("url"));

        return parameters;
    }

    @Override
    public Object execute(Object input) {
        try {
            Map<String, Object> params = (Map<String, Object>) input;
            String url = (String) params.get("url");
            String mode = (String) params.getOrDefault("mode", "markdown");

            log.info("{} web_fetch start, url={}", agentContext.getRequestId(), url);

            GenieConfig genieConfig = SpringContextHolder.getApplicationContext().getBean(GenieConfig.class);
            String baseUrl = genieConfig.getCrispixToolUrl();

            OkHttpClient client = new OkHttpClient.Builder()
                    .connectTimeout(10, TimeUnit.SECONDS)
                    .readTimeout(30, TimeUnit.SECONDS)
                    .callTimeout(30, TimeUnit.SECONDS)
                    .build();

            SearchRequest request = SearchRequest.builder().url(url).mode(mode).build();

            RequestBody body = RequestBody.create(
                    MediaType.parse("application/json"), JSON.toJSONString(request));

            Request httpRequest = new Request.Builder()
                    .url(baseUrl + "/api/v1/search/fetch").post(body).build();

            try (Response response = client.newCall(httpRequest).execute()) {
                if (!response.isSuccessful() || response.body() == null) {
                    return "网页抓取失败: HTTP " + response.code();
                }

                SearchResponse fetchResponse = JSON.parseObject(
                        response.body().string(), SearchResponse.class);

                List<SearchResultItem> results = fetchResponse.getResults();
                if (results == null || results.isEmpty()) {
                    return "网页抓取结果为空，URL: " + url;
                }

                StringBuilder sb = new StringBuilder();
                sb.append("网页抓取结果:\n\n");
                for (SearchResultItem r : results) {
                    sb.append("标题: ").append(r.getTitle()).append("\n");
                    sb.append("URL: ").append(r.getUrl()).append("\n");
                    String content = r.getSnippet();
                    if (content != null) {
                        int maxLen = "branding".equals(mode) ? 2000 : 3000;
                        if (content.length() > maxLen) {
                            content = content.substring(0, maxLen) + "\n...(内容过长，已截断)";
                        }
                        sb.append("内容:\n").append(content).append("\n");
                    }
                }
                return sb.toString();
            }
        } catch (Exception e) {
            log.error("{} web_fetch error", agentContext.getRequestId(), e);
            return "网页抓取异常: " + e.getMessage();
        }
    }
}