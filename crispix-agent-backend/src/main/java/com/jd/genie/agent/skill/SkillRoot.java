package com.jd.genie.agent.skill;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.nio.file.Path;

/**
 * 一个 skills root（扫描根目录）描述。
 * precedence 越大优先级越高；同名 skill 以高优先级覆盖低优先级。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class SkillRoot {
    private Path root;
    private String source;
    private int precedence;
}

