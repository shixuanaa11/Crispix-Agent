package com.jd.genie.manager.upload;

import cn.hutool.core.io.FileUtil;
import cn.hutool.core.util.StrUtil;
import cn.hutool.http.HttpResponse;
import cn.hutool.http.HttpStatus;
import cn.hutool.http.HttpUtil;
import cn.hutool.http.Method;

import com.jd.genie.common.ErrorCode;
import com.jd.genie.exception.BesinessException;
import com.jd.genie.exception.ThrowUtils;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.io.File;
import java.net.MalformedURLException;
import java.net.SocketTimeoutException;
import java.net.URL;
import java.util.Arrays;
import java.util.List;


/**
 * 对象存储图片url上传类
 */
@Service
@Slf4j
public class UrlPictureUploadTemplateImpl extends PictureUploadTemplate {

    private static final int DEFAULT_DOWNLOAD_TIMEOUT_MS = 120_000;

    @Override
    protected void validPicture(Object inputSource) {
        String fileUrl = (String) inputSource;
//        校验非空
        ThrowUtils.throwIf(fileUrl == null, ErrorCode.PARAMS_ERROR, "文件地址为空");
//        校验URL格式

        try {
//            这里利用java自带的URL,new一个对象来校验,有问题就抛异常
            new URL(fileUrl);
        } catch (MalformedURLException e) {
            throw new BesinessException(ErrorCode.PARAMS_ERROR, "文件地址格式错误");
        }
//        校验URL协议(如果不是以http或者https开头就有问题)
        ThrowUtils.throwIf(!fileUrl.startsWith("http://") && !fileUrl.startsWith("https://"), ErrorCode.PARAMS_ERROR, "仅支持 http 或 https 协议的文件地址");    // 3. 发送 HEAD 请求以验证文件是否存在

        //  发送 HEAD 请求以验证文件是否存在（带超时，避免卡住）
        int headTimeoutMs = getDownloadTimeoutMs();
        try (HttpResponse response = HttpUtil.createRequest(Method.HEAD, fileUrl)
                .timeout(headTimeoutMs)
                .execute()) {
            // 未正常返回，无需执行其他判断 注意不要抛异常
            if (response.getStatus() != HttpStatus.HTTP_OK) {
                return;
            }
            // 4. 校验文件类型（取主类型，忽略 charset 等参数）
            String contentType = response.header("Content-Type");
            if (StrUtil.isNotBlank(contentType)) {
                String contentTypeMain = contentType.split(";")[0].trim().toLowerCase();
                // 允许的图片类型 + CDN 常见的二进制流类型（如 CloudFront 返回 binary/octet-stream）
                final List<String> ALLOW_CONTENT_TYPES = Arrays.asList(
                        "image/jpeg", "image/jpg", "image/png", "image/webp",
                        "application/octet-stream", "binary/octet-stream");
                ThrowUtils.throwIf(!ALLOW_CONTENT_TYPES.contains(contentTypeMain),
                        ErrorCode.PARAMS_ERROR, "文件类型错误");
            }
            // 5. 校验文件大小
            String contentLengthStr = response.header("Content-Length");
            if (StrUtil.isNotBlank(contentLengthStr)) {
                try {
                    long contentLength = Long.parseLong(contentLengthStr);
                    final long TWENTY_MB = 20 * 1024 * 1024L; // 限制文件大小为 20MB
                    ThrowUtils.throwIf(contentLength > TWENTY_MB, ErrorCode.PARAMS_ERROR, "文件大小不能超过 20M");
                } catch (NumberFormatException e) {
                    throw new BesinessException(ErrorCode.PARAMS_ERROR, "文件大小格式错误");
                }
            }
        } catch (Exception e) {
            Throwable cause = e.getCause() != null ? e.getCause() : e;
            if (cause instanceof SocketTimeoutException) {
                throw new BesinessException(ErrorCode.OPERATION_ERROR, "文件地址访问超时，请检查链接或稍后重试");
            }
            throw new BesinessException(ErrorCode.OPERATION_ERROR, "无法访问文件地址: " + (cause.getMessage() != null ? cause.getMessage() : "网络异常"));
        }
    }

    @Override
    protected String getOriginFilename(Object inputSource) {
        String fileUrl = (String) inputSource;
        // 修改：使用FileUtil.getName()获取完整文件名（包含扩展名）
        // 如果URL中没有文件名或扩展名，使用默认扩展名

        return FileUtil.getName(fileUrl);
    }

    @Override
    protected String processFile(Object inputSource, File file) throws Exception {

        String fileUrl = (String) inputSource;
        int timeoutMs = getDownloadTimeoutMs();
        long startMs = System.currentTimeMillis();
        log.info("开始下载文件, url={} bytes, costMs={}", fileUrl, System.currentTimeMillis() - startMs);
        try {
            long size = HttpUtil.downloadFile(fileUrl, file, timeoutMs);
            log.info("下载文件完成, url={}, size={} bytes, costMs={}", fileUrl, size, System.currentTimeMillis() - startMs);
            return "url";
        } catch (Exception e) {
            long costMs = System.currentTimeMillis() - startMs;
            Throwable cause = e.getCause() != null ? e.getCause() : e;
            if (cause instanceof SocketTimeoutException) {
                log.warn("URL 文件下载超时, url={}, timeoutMs={}, costMs={}", fileUrl, timeoutMs, costMs);
                throw new BesinessException(ErrorCode.OPERATION_ERROR, "文件下载超时，请稍后重试或更换图片地址");
            }
            log.error("URL 文件下载失败, url={}, costMs={}", fileUrl, costMs, e);
            throw new BesinessException(ErrorCode.OPERATION_ERROR, "文件下载失败: " + (cause.getMessage() != null ? cause.getMessage() : "网络异常"));
        }
    }

    private int getDownloadTimeoutMs() {
        if (cosClientConfig != null && cosClientConfig.getUrlDownloadTimeoutMs() != null && cosClientConfig.getUrlDownloadTimeoutMs() > 0) {
            return cosClientConfig.getUrlDownloadTimeoutMs();
        }
        return DEFAULT_DOWNLOAD_TIMEOUT_MS;
    }
}
