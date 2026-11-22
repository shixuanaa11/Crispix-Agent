package com.jd.genie.agent.enums;

import lombok.Getter;

/**
 * 智能体类型
 */
@Getter
public enum AgentType {
    COMPREHENSIVE(1),
    WORKFLOW(2),
    PLAN_SOLVE(3),
    ROUTER(4),
    REACT(5);

    private final Integer value;

    AgentType(Integer value) {
        this.value = value;
    }

    public static AgentType fromCode(int value) {
        for (AgentType type : AgentType.values()) {
            if (type.value == value) {
                return type;
            }
        }
        throw new IllegalArgumentException("Invalid AgentType code: " + value);
    }
}