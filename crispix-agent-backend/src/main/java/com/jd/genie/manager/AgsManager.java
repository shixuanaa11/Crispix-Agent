package com.jd.genie.manager;

import com.alibaba.fastjson.JSON;
import com.alibaba.fastjson.JSONObject;
import com.jd.genie.agent.storage.StorageTemplate;
import com.jd.genie.config.AgentWorkspaceProperties;
import com.jd.genie.config.GenieConfig;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import okhttp3.*;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/**
 * AGS 工作区通用方法类。
 *
 * <p>腾讯云 AGS 沙箱模式的 HTTP 客户端：与搜索工具共用 crispix-tool 单服务
 * （{@link GenieConfig#getCrispixToolUrl()}），发起 {@code /read}、{@code /write}、
 * {@code /modify}、{@code /exec} 等工作区请求，文件持久化由 AGS + COS 挂载完成。
 *
 * <p>本类是沙箱存储策略（{@link SandboxStorageTemplate}）的底层传输实现，
 * 只负责"怎么远程读写工作区"，不关心上层业务语义。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class AgsManager {

    private final AgentWorkspaceProperties workspaceProperties;
    private final GenieConfig genieConfig;

    private static final MediaType JSON_MEDIA = MediaType.get("application/json; charset=utf-8");

    /**
     * 创建 OkHttp 客户端，超时取自配置（connect 60s，读/写/整体为请求超时，至少 30s）。
     *
     * @return 配置好的 OkHttpClient
     */
    private OkHttpClient client() {
        int timeout = Math.max(30, workspaceProperties.getRequestTimeoutSeconds());
        return new OkHttpClient.Builder()
                .connectTimeout(60, TimeUnit.SECONDS)
                .readTimeout(timeout, TimeUnit.SECONDS)
                .writeTimeout(timeout, TimeUnit.SECONDS)
                .callTimeout(timeout, TimeUnit.SECONDS)
                .build();
    }

    /**
     * crispix-tool 服务基础地址（去尾部斜杠）。
     *
     * @return 基础 URL，如 {@code http://host:port}
     */
    private String baseUrl() {
        String url = genieConfig.getCrispixToolUrl();
        return url.endsWith("/") ? url.substring(0, url.length() - 1) : url;
    }

    /**
     * 读取工作区文件全文。
     *
     * @param workspaceId  会话隔离键，通常等于 sessionId / conversationId
     * @param relativePath 工作区内相对路径
     * @return 文件内容；不存在或调用失败时返回 {@code null}
     */
    public String readFile(String workspaceId, String relativePath) {
        JSONObject resp = post("/read", body(workspaceId, relativePath));
        if (resp == null || !Boolean.TRUE.equals(resp.getBoolean("success"))) {
            return null;
        }
        return resp.getString("result");
    }

    /**
     * 写入或覆盖工作区文件。
     *
     * @param workspaceId  会话隔离键
     * @param relativePath 工作区内相对路径
     * @param content      写入内容，可为空字符串
     * @return 给调用方看的成功或失败文案
     */
    public String writeFile(String workspaceId, String relativePath, String content) {
        Map<String, Object> req = body(workspaceId, relativePath);
        req.put("content", content != null ? content : "");
        JSONObject resp = post("/write", req);
        return formatResult(resp, "文件写入失败");
    }

    /**
     * 精确替换文件中唯一匹配的文本片段（edit_file Tool 语义）。
     *
     * @param workspaceId  会话隔离键
     * @param relativePath 工作区内相对路径
     * @param oldContent   待替换原文
     * @param newContent   替换后的新文本
     * @return 给调用方看的成功或失败文案
     */
    public String modifyFile(String workspaceId, String relativePath, String oldContent, String newContent) {
        Map<String, Object> req = body(workspaceId, relativePath);
        req.put("oldContent", oldContent);
        req.put("newContent", newContent);
        JSONObject resp = post("/modify", req);
        return formatResult(resp, "文件编辑失败");
    }

    /**
     * 在文件末尾追加一行（Memory 事件流 events.jsonl 等场景使用）。
     *
     * @param workspaceId  会话隔离键
     * @param relativePath 工作区内相对路径
     * @param line         单行内容，不含换行符
     */
    public void appendLine(String workspaceId, String relativePath, String line) {
        String existing = readFile(workspaceId, relativePath);
        writeFile(workspaceId, relativePath, (existing != null ? existing : "") + line + "\n");
    }

    /**
     * 读取文件末尾 N 行（Memory offload 摘要等场景使用）。
     *
     * @param workspaceId  会话隔离键
     * @param relativePath 工作区内相对路径
     * @param lines        读取行数
     * @return 末尾内容；文件不存在时返回空字符串
     */
    public String readTail(String workspaceId, String relativePath, int lines) {
        String content = readFile(workspaceId, relativePath);
        if (content == null || content.isEmpty()) {
            return "";
        }
        String[] parts = content.split("\n");
        int from = Math.max(0, parts.length - lines);
        StringBuilder sb = new StringBuilder();
        for (int i = from; i < parts.length; i++) {
            if (i > from) {
                sb.append('\n');
            }
            sb.append(parts[i]);
        }
        return sb.toString();
    }

    /**
     * 在工作区根目录执行 Bash 命令（bash_tool 使用）。
     *
     * @param workspaceId 会话隔离键
     * @param command     Shell 命令
     * @return 退出码、stdout、stderr
     */
    public StorageTemplate.BashResult exec(String workspaceId, String command) {
        Map<String, Object> req = new HashMap<>();
        req.put("workspaceId", workspaceId);
        req.put("command", command);
        JSONObject resp = post("/exec", req);
        if (resp == null) {
            return new StorageTemplate.BashResult(-1, "", "crispix-tool 无响应");
        }
        if (Boolean.TRUE.equals(resp.getBoolean("success"))) {
            JSONObject data = resp.getJSONObject("result");
            if (data != null) {
                return new StorageTemplate.BashResult(
                        data.getIntValue("exit_code"),
                        data.getString("stdout"),
                        data.getString("stderr"));
            }
            return new StorageTemplate.BashResult(0, resp.getString("result"), "");
        }
        return new StorageTemplate.BashResult(-1, "", resp.getString("error"));
    }

    /**
     * 构造读写请求的公共参数体。
     *
     * @param workspaceId  会话隔离键
     * @param relativePath 工作区内相对路径
     * @return 请求参数 Map
     */
    private Map<String, Object> body(String workspaceId, String relativePath) {
        Map<String, Object> req = new HashMap<>();
        req.put("workspaceId", workspaceId);
        req.put("relativeFilePath", relativePath);
        return req;
    }

    /**
     * 发起 POST 请求并解析 JSON 响应。
     *
     * @param path API 路径（如 {@code /read}）
     * @param body 请求体
     * @return 响应 JSON；无响应体或调用异常时返回 {@code null}
     */
    private JSONObject post(String path, Map<String, Object> body) {
        Request request = new Request.Builder()
                .url(baseUrl() + path)
                .post(RequestBody.create(JSON.toJSONString(body), JSON_MEDIA))
                .addHeader("Content-Type", "application/json")
                .build();
        try (Response response = client().newCall(request).execute()) {
            if (response.body() == null) {
                log.warn("[AgsWorkspace] empty body path={}", path);
                return null;
            }
            return JSON.parseObject(response.body().string());
        } catch (IOException e) {
            log.error("[AgsWorkspace] call failed path={}: {}", path, e.getMessage());
            return null;
        }
    }

    /**
     * 统一格式化写操作的返回文案。
     *
     * @param resp     响应 JSON；可能为 {@code null}
     * @param fallback 失败时的默认前缀（如 {@code 文件写入失败}）
     * @return 成功时返回结果文案，失败时返回含错误信息的文案
     */
    private static String formatResult(JSONObject resp, String fallback) {
        if (resp == null) {
            return fallback + ": crispix-tool 无响应";
        }
        if (Boolean.TRUE.equals(resp.getBoolean("success"))) {
            return resp.getString("result");
        }
        String err = resp.getString("error");
        return fallback + (err != null ? ": " + err : "");
    }
}