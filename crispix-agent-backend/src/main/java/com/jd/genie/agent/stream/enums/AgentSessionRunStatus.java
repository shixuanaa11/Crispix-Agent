package com.jd.genie.agent.stream.enums;

import org.apache.commons.lang3.StringUtils;

/**
 * 用户消息段 Agent 运行态枚举，持久化于 {@code message_session.run_status}。
 *
 * <p>与产品级 {@code initStatus} 联动：以 conversation 下最新 session 的状态决定页面是否展示「执行中」。</p>
 *
 * @author axuan
 * @since 1.0.0
 */
public enum AgentSessionRunStatus {

    /** 本轮 Agent 正在执行 */
    RUNNING,

    /** 本轮 Agent 正常结束 */
    COMPLETED,

    /** 本轮 Agent 异常终止或链路失败 */
    FAILED;

    /**
     * 从数据库字符串解析运行态；未知或空值按已完成处理，避免历史数据阻塞展示。
     *
     * @param code 持久化字符串，可为 null
     * @return 解析后的运行态，空值时返回 {@link #COMPLETED}
     */
    public static AgentSessionRunStatus fromCode(String code) {
        if (StringUtils.isBlank(code)) {
            return COMPLETED;
        }
        try {
            return valueOf(code.trim().toUpperCase());
        } catch (IllegalArgumentException ex) {
            return COMPLETED;
        }
    }

    /**
     * @return 与枚举名一致的持久化码
     */
    public String code() {
        return name();
    }

    /**
     * @return 是否处于执行中
     */
    public boolean isRunning() {
        return this == RUNNING;
    }
}
