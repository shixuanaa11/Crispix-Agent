package com.jd.genie.agent.skill;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 同名 skill 覆盖合并器。
 *
 * <p>输入列表必须按低优先级 -> 高优先级排序；后写入覆盖先写入。</p>
 */
public class SkillMerger {
    public Map<String, SkillEntry> mergeLowToHigh(List<List<SkillEntry>> sourcesLowToHigh) {
        Map<String, SkillEntry> merged = new LinkedHashMap<>();
        if (sourcesLowToHigh == null) return merged;
        for (List<SkillEntry> list : sourcesLowToHigh) {
            if (list == null) continue;
            for (SkillEntry e : list) {
                if (e == null || e.getName() == null) continue;
                merged.put(e.getName(), e);
            }
        }
        return merged;
    }
}

