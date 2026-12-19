package com.example.controller.guest;

import com.example.dto.guest.response.review.ProductReviewResponse;
import com.example.service.review.ProductReviewService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.codec.multipart.FilePart;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import reactor.core.publisher.Mono;

import java.util.List;
import java.util.Map;

@RestController
@RequiredArgsConstructor
@RequestMapping("/guest")
public class GuestReviewController {
    private final ProductReviewService reviewService;

    @GetMapping("/products/{productId}/reviews")
    public Mono<ProductReviewResponse.Summary> getProductReviews(
            @PathVariable Long productId,
            @RequestParam(required = false) Integer rating,
            @RequestParam(defaultValue = "false") boolean withMedia) {
        return reviewService.getApprovedReviewsForProduct(productId, rating, withMedia);
    }

    @PostMapping("/products/{productId}/reviews")
    public Mono<ProductReviewResponse> createReview(
            @PathVariable Long productId,
            @RequestBody CreateReviewRequest request,
            Authentication authentication) {
        JwtAuthenticationToken jwt = requireCustomer(authentication);
        String username = jwt.getToken().getSubject();
        String email = jwt.getToken().getClaimAsString("email");
        String authorName = (request.authorName() != null && !request.authorName().isBlank())
                ? request.authorName()
                : (jwt.getToken().getClaimAsString("name") != null ? jwt.getToken().getClaimAsString("name") : username);
        return reviewService.createReview(
                productId,
                username,
                authorName,
                email,
                request.rating(),
                request.title(),
                request.comment(),
                request.media());
    }

    @PostMapping(value = "/reviews/media", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public Mono<ProductReviewService.UploadedMedia> uploadReviewMedia(
            @RequestPart("file") FilePart file,
            Authentication authentication) {
        requireCustomer(authentication);
        return reviewService.uploadReviewMedia(file);
    }

    @GetMapping("/profile/avatar")
    public Mono<Map<String, String>> getAvatar(Authentication authentication) {
        JwtAuthenticationToken jwt = requireCustomer(authentication);
        return reviewService.getAvatarUrl(jwt.getToken().getSubject())
                .map(url -> Map.of("avatarUrl", url));
    }

    @PostMapping(value = "/profile/avatar", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public Mono<Map<String, String>> uploadAvatar(
            @RequestPart("file") FilePart file,
            Authentication authentication) {
        JwtAuthenticationToken jwt = requireCustomer(authentication);
        return reviewService.uploadAvatar(jwt.getToken().getSubject(), file)
                .map(url -> Map.of("avatarUrl", url));
    }

    private JwtAuthenticationToken requireCustomer(Authentication authentication) {
        if (authentication instanceof JwtAuthenticationToken jwt && jwt.isAuthenticated()) {
            return jwt;
        }
        throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Debes iniciar sesión para realizar esta acción.");
    }

    public record CreateReviewRequest(
            int rating,
            String title,
            String comment,
            String authorName,
            List<ProductReviewService.CreateMediaInput> media
    ) {}
}
