package com.jd.genie.data.vo;

import lombok.Data;

import java.io.Serial;
import java.io.Serializable;

@Data
public class UploadPicVo implements Serializable {
    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 图片id
     */
    private String FileId;
}
