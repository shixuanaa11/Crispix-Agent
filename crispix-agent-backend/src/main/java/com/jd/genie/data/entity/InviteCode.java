package com.jd.genie.data.entity;

import com.mybatisflex.annotation.Id;
import com.mybatisflex.annotation.KeyType;
import com.mybatisflex.annotation.Table;
import java.io.Serializable;
import java.time.LocalDateTime;

import java.io.Serial;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 邀请码表 实体类。
 *
 * @author axuan
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Table("invite_code")
public class InviteCode implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    @Id(keyType = KeyType.Auto)
    private Long id;

    /**
     * 邀请码（唯一索引）
     */
    private String code;

    /**
     * 状态：0-未使用，1-已使用
     */
    private Integer status;

    /**
     * 使用该邀请码的用户ID
     */
    private String usedByUserId;

    /**
     * 使用时间
     */
    private LocalDateTime usedAt;

    /**
     * 创建者（管理员ID）
     */
    private String createdBy;

    /**
     * 创建时间
     */
    private LocalDateTime createdAt;

    /**
     * 过期时间（NULL表示永不过期）- 邀请码可被使用的截止时间
     */
    private LocalDateTime expireAt;

    /**
     * 激活后会员有效天数（NULL表示永久会员）
     */
    private Integer memberDurationDays;

}
