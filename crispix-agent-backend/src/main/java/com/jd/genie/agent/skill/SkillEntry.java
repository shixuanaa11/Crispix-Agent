package com.jd.genie.agent.skill;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.nio.file.Path;
import java.util.Map;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class SkillEntry {
    private String name;
    private String description;
    private Path skillMdPath;
    private Path baseDir;
    private String source;
    private Map<String, String> frontmatter;
    private String rawSkillMd;
}

