package com.jd.genie.agent.memory.core.store.model;

/**
 * L1 检索可选过滤条件（{@code memory_search} 工具 / store 层 SQL 或向量 payload 过滤）。
 *
 * @param type      记忆类型：persona / episodic / instruction；null 表示不过滤
 * @param sceneName 场景名精确匹配；null 表示不过滤
 */
public record MemorySearchFilter(String type, String sceneName) {

    private static final MemorySearchFilter EMPTY = new MemorySearchFilter(null, null);

    public static MemorySearchFilter empty() {
        return EMPTY;
    }

    public static MemorySearchFilter of(String type, String sceneName) {
        String t = blankToNull(type);
        String s = blankToNull(sceneName);
        if (t == null && s == null) {
            return EMPTY;
        }
        return new MemorySearchFilter(t, s);
    }

    public boolean isEmpty() {
        return type == null && sceneName == null;
    }

    public boolean hasType() {
        return type != null;
    }

    public boolean hasSceneName() {
        return sceneName != null;
    }

    private static String blankToNull(String v) {
        if (v == null) {
            return null;
        }
        String t = v.trim();
        return t.isEmpty() ? null : t;
    }
}
