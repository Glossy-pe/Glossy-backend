package com.example.dto.guest.response.product;

import java.util.List;

public record FacetGroupResponse(Long id, String name, String slug, List<FacetValueResponse> values) {
    public record FacetValueResponse(Long id, String name, String slug, Long groupId, long productCount) {
        public FacetValueResponse(Long id, String name, String slug, Long groupId) {
            this(id, name, slug, groupId, 0L);
        }
    }
}
