package com.jd.genie.agent.enums;

import com.fasterxml.jackson.annotation.JsonValue;

/**
 * 向量存储选型 sqlite/vikingDB/pgvector
 */
public enum vectorStore {
    /**
     * 本地sqlite-vec
     */
    SQLITE("sqlite"),

    /**
     * 字节火山Viking向量库
     */
    VIKINGDB("vikingDB"),

    /**
     * 自托管 pg + pgvector（单库免双写，数据体 + 向量同表）
     */
    PGVECTOR("pgvector");

    private final String value;

    vectorStore(String value) {
        this.value = value;
    }


    @JsonValue
    public String getValue() {
        return value;
    }

    /**
     * 大小写不敏感地按配置值解析枚举（yml 可能写 vikingdb / vikingDB / pgvector 等）。
     *
     * @param value 配置值；null / 未知返回 {@code null}
     * @return 匹配的枚举；未命中返回 {@code null}
     */
    public static vectorStore fromValue(String value) {
        if (value == null) {
            return null;
        }
        for (vectorStore store : values()) {
            if (store.value.equalsIgnoreCase(value)) {
                return store;
            }
        }
        return null;
    }

    /**
     * 判断当前枚举是否匹配给定配置值（大小写不敏感）。
     *
     * @param provider 配置值
     * @return 匹配返回 {@code true}
     */
    public boolean matches(String provider) {
        return provider != null && value.equalsIgnoreCase(provider);
    }

    @Override
    public String toString() {
        return value;
    }
}
