package com.jd.genie.manager.upload;

import cn.hutool.core.io.FileUtil;

import com.jd.genie.common.ErrorCode;
import com.jd.genie.exception.BesinessException;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.io.File;
import java.util.Arrays;
import java.util.List;

/**
 * 对象存储文件上传类
 */
@Service
public class FilePictureUploadTemplateImpl extends PictureUploadTemplate {
    @Override
    protected void validPicture(Object inputSource) {
//        强转一下
        MultipartFile multipartFile = (MultipartFile) inputSource;
        //        检验文件大小
        long size = multipartFile.getSize();
        final long FIVE_M=1024 * 1024 * 20;
        if (size > FIVE_M) {
            throw new BesinessException(ErrorCode.PARAMS_ERROR,"文件大小不能超过20M");
        }
//        校验文件后缀
        String suffix = FileUtil.getSuffix(multipartFile.getOriginalFilename());
//        允许上传的文件列表
        final List<String> ALLOW_FORMAT_LIST = Arrays.asList("png", "jpg", "jpeg", "bmp", "gif","webp");

        if (!ALLOW_FORMAT_LIST.contains(suffix)) {
            throw new BesinessException(ErrorCode.PARAMS_ERROR,"文件类型错误");
        }

    }

    @Override
    protected String getOriginFilename(Object inputSource) {
        //        强转一下
        MultipartFile multipartFile = (MultipartFile) inputSource;
        return multipartFile.getOriginalFilename();
    }

    @Override
    protected String processFile(Object inputSource, File file) throws Exception {
        //        强转一下
        MultipartFile multipartFile = (MultipartFile) inputSource;
        multipartFile.transferTo(file);
        return "file";
    }
}
