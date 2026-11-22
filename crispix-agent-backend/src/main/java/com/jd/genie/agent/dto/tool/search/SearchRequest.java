package com.jd.genie.agent.dto.tool.search;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class SearchRequest {
    private String query;
    private Integer maxResults;
    private String imageUrl;
    private String description;
    private String url;
    private String mode;
}