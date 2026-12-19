package com.example.controller.Manager;

import com.example.dto.guest.response.review.ProductReviewResponse;
import com.example.service.review.ProductReviewService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

@RestController
@RequiredArgsConstructor
@RequestMapping("/manager/reviews")
public class ManagerReviewController {
    private final ProductReviewService reviewService;

    @GetMapping
    public Flux<ProductReviewResponse> list(@RequestParam(defaultValue = "PENDING") String status) {
        return reviewService.getManagerReviews(status);
    }

    @PatchMapping("/{id}/status")
    public Mono<ProductReviewResponse> moderate(@PathVariable Long id, @RequestBody ModerateRequest request) {
        return reviewService.moderateReview(id, request.status());
    }

    @DeleteMapping("/{id}")
    public Mono<Void> delete(@PathVariable Long id) {
        return reviewService.deleteReview(id);
    }

    public record ModerateRequest(String status) {}
}
