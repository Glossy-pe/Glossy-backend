package com.example.dto.guest.response.review;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

public record ProductReviewResponse(
        Long id,
        Long productId,
        String productName,
        String authorName,
        String authorAvatarUrl,
        int rating,
        String title,
        String comment,
        String status,
        LocalDateTime createdAt,
        LocalDateTime moderatedAt,
        List<MediaItem> media
) {
    public record MediaItem(Long id, String url, String mediaType) {}

    public record Summary(
            double averageRating,
            long totalReviews,
            Map<Integer, Long> distribution,
            List<ProductReviewResponse> reviews
    ) {}
}
