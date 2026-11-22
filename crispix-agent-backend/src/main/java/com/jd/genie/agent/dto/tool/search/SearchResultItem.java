package com.jd.genie.agent.dto.tool.search;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class SearchResultItem {
    private String title;
    private String url;
    private String snippet;
    private String source;
    private Double score;
}