package com.jd.genie.agent.dto.tool.search;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import java.util.List;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class SearchResponse {
    private List<SearchResultItem> results;
    private String providerUsed;
    private Boolean fallbackTriggered;
    private Double latencyMs;
    private String modelReply;
}