package com.jd.genie.model.dto;

import com.alibaba.fastjson.JSON;
import com.jd.genie.data.Service.PictureService;
import com.jd.genie.data.entity.Picture;
import jakarta.annotation.Resource;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serial;
import java.io.Serializable;
import java.util.ArrayList;
import java.util.List;


/**
 * 附件类，可以上传附件
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public  class Attachment implements Serializable {


    @Resource
    private PictureService pictureService;

    @Serial
    private static final long serialVersionUID = 1L;
    private String fileId;
    private String name;
    private String type;
    private Long size;
    private String url;


}