package com.jd.genie.agent.memory.llm;

/**
 * 记忆模块内部 LLM 调用场景，用于按任务选择对应模型配置。
 *
 * @author axuan
 * @since 1.0.0
 */
public enum MemoryLlmTask {

    /** L1 事实卡抽取场景 */
    L1,

    /** L1.5 任务生命周期判定（门神）场景 */
    L15,

    /** L2 场景整合场景 */
    L2,

    /** L3 用户画像场景 */
    L3,

    /** 工具结果 offload 摘要场景 */
    OFFLOAD,

    /** 未指定任务时使用的默认场景 */
    DEFAULT
}
