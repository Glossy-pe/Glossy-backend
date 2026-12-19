package com.example.dto.guest.response.product;

import java.math.BigDecimal;
import java.util.List;

public record CatalogFiltersResponse(
        List<BrandFilterOption> brands,
        PriceRange priceRange,
        List<FacetGroupResponse> facetGroups,
        List<RatingOption> ratings
) {
    public record BrandFilterOption(Long id, String name, long productCount) {}
    public record PriceRange(BigDecimal min, BigDecimal max) {}
    public record RatingOption(int minStars, long productCount) {}
}
