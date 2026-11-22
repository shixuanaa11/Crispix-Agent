package com.jd.genie.service;

import com.jd.genie.agent.agent.BaseAgent;
import com.jd.genie.model.dto.ContextBreakdown;

/**
 * 上下文窗口计量器接口（v2 双层指标）。
 */
public interface ContextWindowMeter {

    /**
     * 计量并上报当前上下文窗口用量（含峰值追踪）。
     */
    ContextBreakdown measureAndReport(BaseAgent agent, String filesText, String skillsText);
}
