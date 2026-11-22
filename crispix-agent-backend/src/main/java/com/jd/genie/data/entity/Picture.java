package com.jd.genie.data.entity;

import com.mybatisflex.annotation.Column;
import com.mybatisflex.annotation.Id;
import com.mybatisflex.annotation.Table;
import java.io.Serializable;

import java.io.Serial;
import java.util.Date;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 图片 实体类。
 *
 * @author axuan
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Table("picture")
public class Picture implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * id
     */
    @Id
    @Column("id")
    private String id;

    /**
     * 图片 url
     */
    @Column("url")
    private String url;

    /**
     * 图片名称
     */
    @Column("name")
    private String name;

    /**
     * 图片体积
     */
    @Column("picSize")
    private Long picSize;

    /**
     * 图片宽度
     */
    @Column("picWidth")
    private Integer picWidth;

    /**
     * 图片高度
     */
    @Column("picHeight")
    private Integer picHeight;

    /**
     * 图片宽高比例
     */
    @Column("picScale")
    private Double picScale;

    /**
     * 图片格式
     */
    @Column("picFormat")
    private String picFormat;

    /**
     * 创建用户 id
     */
    @Column("userId")
    private Long userId;

    /**
     * 创建时间
     */
    @Column("createTime")
    private Date createTime;

    /**
     * 更新时间
     */
    @Column("updateTime")
    private Date updateTime;

    /**
     * 图片主色调
     */
    @Column("picColor")
    private String picColor;

    /**
     * 是否删除
     */
    @Column(value = "isDelete", isLogicDelete = true)
    private Integer isDelete;

}
