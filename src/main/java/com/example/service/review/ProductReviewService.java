package com.example.service.review;

import com.example.dto.guest.response.review.ProductReviewResponse;
import com.example.service.manager.images.CloudflareStorageService;
import org.springframework.http.HttpStatus;
import org.springframework.http.codec.multipart.FilePart;
import org.springframework.r2dbc.core.DatabaseClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

@Service
public class ProductReviewService {
    private final DatabaseClient db;
    private final CloudflareStorageService storageService;

    public ProductReviewService(DatabaseClient db, CloudflareStorageService storageService) {
        this.db = db;
        this.storageService = storageService;
    }

    // ── Avatares de cliente ────────────────────────────────────────────────

    public Mono<String> getAvatarUrl(String username) {
        if (username == null || username.isBlank()) return Mono.just("");
        return db.sql("SELECT avatar_url FROM customer_avatar WHERE username = :username")
                .bind("username", username.trim().toLowerCase(Locale.ROOT))
                .map((row, meta) -> row.get("avatar_url", String.class))
                .one()
                .defaultIfEmpty("");
    }

    public Mono<String> uploadAvatar(String username, FilePart filePart) {
        if (username == null || username.isBlank()) {
            return Mono.error(new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Debes iniciar sesión."));
        }
        String contentType = filePart.headers().getContentType() != null
                ? filePart.headers().getContentType().toString().toLowerCase(Locale.ROOT)
                : "";
        if (!contentType.startsWith("image/")) {
            return Mono.error(new ResponseStatusException(HttpStatus.BAD_REQUEST, "La foto de perfil debe ser una imagen."));
        }
        String normalizedUser = username.trim().toLowerCase(Locale.ROOT);
        return storageService.upload(filePart, "avatars")
                .flatMap(url -> db.sql("""
                        INSERT INTO customer_avatar(username, avatar_url, updated_at)
                        VALUES (:username, :url, NOW())
                        ON CONFLICT(username) DO UPDATE SET avatar_url = EXCLUDED.avatar_url, updated_at = NOW()
                        """)
                        .bind("username", normalizedUser)
                        .bind("url", url)
                        .fetch().rowsUpdated()
                        .thenReturn(url));
    }

    // ── Subida de fotos/videos para reseñas ────────────────────────────────

    public Mono<UploadedMedia> uploadReviewMedia(FilePart filePart) {
        String contentType = filePart.headers().getContentType() != null
                ? filePart.headers().getContentType().toString().toLowerCase(Locale.ROOT)
                : "";
        String mediaType;
        if (contentType.startsWith("image/")) {
            mediaType = "IMAGE";
        } else if (contentType.startsWith("video/")) {
            mediaType = "VIDEO";
        } else {
            return Mono.error(new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "Solo se permiten imágenes o videos en las reseñas."));
        }
        return storageService.upload(filePart, "reviews")
                .map(url -> new UploadedMedia(url, mediaType));
    }

    // ── Reseñas Guest ──────────────────────────────────────────────────────

    public Mono<ProductReviewResponse.Summary> getApprovedReviewsForProduct(
            Long productId, Integer ratingFilter, boolean withMediaOnly) {
        Mono<List<Integer>> allRatingsMono = db.sql("""
                SELECT rating FROM product_review
                WHERE product_id = :productId AND status = 'APPROVED'
                """)
                .bind("productId", productId)
                .map((row, meta) -> row.get("rating", Integer.class))
                .all().collectList();

        String ratingClause = ratingFilter != null ? " AND r.rating = :ratingFilter " : "";
        String mediaClause = withMediaOnly
                ? " AND EXISTS (SELECT 1 FROM product_review_media m WHERE m.review_id = r.id) "
                : "";

        DatabaseClient.GenericExecuteSpec spec = db.sql("""
                SELECT r.id, r.product_id, p.name AS product_name, r.author_name,
                       ca.avatar_url AS author_avatar_url, r.rating, r.title, r.comment,
                       r.status, r.created_at, r.moderated_at
                FROM product_review r
                JOIN product p ON p.id = r.product_id
                LEFT JOIN customer_avatar ca ON ca.username = LOWER(r.author_username)
                WHERE r.product_id = :productId AND r.status = 'APPROVED'
                """ + ratingClause + mediaClause + " ORDER BY r.created_at DESC, r.id DESC")
                .bind("productId", productId);
        if (ratingFilter != null) spec = spec.bind("ratingFilter", ratingFilter);

        Mono<List<ProductReviewResponse>> reviewsMono = spec
                .map((row, meta) -> mapRow(row))
                .all()
                .concatMap(this::attachMedia)
                .collectList();

        return Mono.zip(allRatingsMono, reviewsMono).map(tuple -> {
            List<Integer> ratings = tuple.getT1();
            List<ProductReviewResponse> reviews = tuple.getT2();
            Map<Integer, Long> dist = new LinkedHashMap<>();
            for (int s = 5; s >= 1; s--) dist.put(s, 0L);
            long sum = 0;
            for (int r : ratings) {
                sum += r;
                dist.computeIfPresent(r, (k, v) -> v + 1);
            }
            double avg = ratings.isEmpty() ? 0.0 : Math.round((sum * 10.0) / ratings.size()) / 10.0;
            return new ProductReviewResponse.Summary(avg, ratings.size(), dist, reviews);
        });
    }

    @Transactional
    public Mono<ProductReviewResponse> createReview(
            Long productId,
            String username,
            String authorName,
            String authorEmail,
            int rating,
            String title,
            String comment,
            List<CreateMediaInput> media) {
        if (rating < 1 || rating > 5) {
            return Mono.error(new ResponseStatusException(HttpStatus.BAD_REQUEST, "La calificación debe estar entre 1 y 5 estrellas."));
        }
        String cleanComment = comment == null ? "" : comment.trim();
        if (cleanComment.isBlank()) {
            return Mono.error(new ResponseStatusException(HttpStatus.BAD_REQUEST, "Escribe un comentario para tu reseña."));
        }
        String cleanAuthor = (authorName == null || authorName.isBlank()) ? username : authorName.trim();
        String cleanTitle = (title == null || title.isBlank()) ? null : title.trim();
        String normalizedUser = username.trim().toLowerCase(Locale.ROOT);

        DatabaseClient.GenericExecuteSpec spec = db.sql("""
                INSERT INTO product_review(product_id, author_username, author_name, author_email, rating, title, comment, status)
                VALUES (:productId, :username, :authorName, :authorEmail, :rating, :title, :comment, 'PENDING')
                RETURNING id, created_at
                """)
                .bind("productId", productId)
                .bind("username", normalizedUser)
                .bind("authorName", cleanAuthor)
                .bind("rating", rating)
                .bind("comment", cleanComment);
        spec = authorEmail == null ? spec.bindNull("authorEmail", String.class) : spec.bind("authorEmail", authorEmail);
        spec = cleanTitle == null ? spec.bindNull("title", String.class) : spec.bind("title", cleanTitle);

        return spec.map((row, meta) -> new CreatedReviewRef(row.get("id", Long.class), row.get("created_at", LocalDateTime.class)))
                .one()
                .flatMap(ref -> {
                    List<CreateMediaInput> safeMedia = media == null ? List.of() : media.stream().limit(6).toList();
                    return Flux.range(0, safeMedia.size())
                            .concatMap(idx -> {
                                CreateMediaInput item = safeMedia.get(idx);
                                String type = "VIDEO".equalsIgnoreCase(item.mediaType()) ? "VIDEO" : "IMAGE";
                                return db.sql("""
                                        INSERT INTO product_review_media(review_id, media_url, media_type, position)
                                        VALUES (:reviewId, :url, :type, :pos)
                                        """)
                                        .bind("reviewId", ref.id())
                                        .bind("url", item.url())
                                        .bind("type", type)
                                        .bind("pos", idx)
                                        .fetch().rowsUpdated();
                            })
                            .then(getReviewById(ref.id()));
                });
    }

    // ── Moderación Manager ─────────────────────────────────────────────────

    public Flux<ProductReviewResponse> getManagerReviews(String status) {
        String normalized = status == null ? "PENDING" : status.trim().toUpperCase(Locale.ROOT);
        boolean filterStatus = List.of("PENDING", "APPROVED", "REJECTED").contains(normalized);
        String where = filterStatus ? "WHERE r.status = :status" : "";
        DatabaseClient.GenericExecuteSpec spec = db.sql("""
                SELECT r.id, r.product_id, p.name AS product_name, r.author_name,
                       ca.avatar_url AS author_avatar_url, r.rating, r.title, r.comment,
                       r.status, r.created_at, r.moderated_at
                FROM product_review r
                JOIN product p ON p.id = r.product_id
                LEFT JOIN customer_avatar ca ON ca.username = LOWER(r.author_username)
                """ + where + " ORDER BY r.created_at DESC, r.id DESC");
        if (filterStatus) spec = spec.bind("status", normalized);
        return spec.map((row, meta) -> mapRow(row)).all().concatMap(this::attachMedia);
    }

    public Mono<ProductReviewResponse> moderateReview(Long reviewId, String status) {
        String normalized = status == null ? "" : status.trim().toUpperCase(Locale.ROOT);
        if (!List.of("APPROVED", "REJECTED", "PENDING").contains(normalized)) {
            return Mono.error(new ResponseStatusException(HttpStatus.BAD_REQUEST, "Estado de moderación inválido."));
        }
        return db.sql("UPDATE product_review SET status = :status, moderated_at = NOW() WHERE id = :id")
                .bind("status", normalized)
                .bind("id", reviewId)
                .fetch().rowsUpdated()
                .flatMap(rows -> rows == 0
                        ? Mono.error(new ResponseStatusException(HttpStatus.NOT_FOUND, "Reseña no encontrada."))
                        : getReviewById(reviewId));
    }

    public Mono<Void> deleteReview(Long reviewId) {
        return db.sql("DELETE FROM product_review WHERE id = :id")
                .bind("id", reviewId)
                .fetch().rowsUpdated()
                .then();
    }

    public Mono<List<Long>> findProductIdsByMinRating(int minRating) {
        return db.sql("""
                SELECT product_id
                FROM product_review
                WHERE status = 'APPROVED'
                GROUP BY product_id
                HAVING AVG(rating) >= :minRating
                """)
                .bind("minRating", minRating)
                .map((row, meta) -> row.get("product_id", Long.class))
                .all().collectList();
    }

    // ── Helpers ────────────────────────────────────────────────────────────

    private Mono<ProductReviewResponse> getReviewById(Long reviewId) {
        return db.sql("""
                SELECT r.id, r.product_id, p.name AS product_name, r.author_name,
                       ca.avatar_url AS author_avatar_url, r.rating, r.title, r.comment,
                       r.status, r.created_at, r.moderated_at
                FROM product_review r
                JOIN product p ON p.id = r.product_id
                LEFT JOIN customer_avatar ca ON ca.username = LOWER(r.author_username)
                WHERE r.id = :id
                """)
                .bind("id", reviewId)
                .map((row, meta) -> mapRow(row))
                .one()
                .flatMap(this::attachMedia);
    }

    private Mono<ProductReviewResponse> attachMedia(ProductReviewResponse review) {
        return db.sql("""
                SELECT id, media_url, media_type
                FROM product_review_media
                WHERE review_id = :reviewId
                ORDER BY position ASC, id ASC
                """)
                .bind("reviewId", review.id())
                .map((row, meta) -> new ProductReviewResponse.MediaItem(
                        row.get("id", Long.class),
                        row.get("media_url", String.class),
                        row.get("media_type", String.class)))
                .all().collectList()
                .map(media -> new ProductReviewResponse(
                        review.id(), review.productId(), review.productName(),
                        review.authorName(), review.authorAvatarUrl(),
                        review.rating(), review.title(), review.comment(),
                        review.status(), review.createdAt(), review.moderatedAt(), media));
    }

    private ProductReviewResponse mapRow(io.r2dbc.spi.Readable row) {
        return new ProductReviewResponse(
                row.get("id", Long.class),
                row.get("product_id", Long.class),
                row.get("product_name", String.class),
                row.get("author_name", String.class),
                row.get("author_avatar_url", String.class),
                row.get("rating", Integer.class),
                row.get("title", String.class),
                row.get("comment", String.class),
                row.get("status", String.class),
                row.get("created_at", LocalDateTime.class),
                row.get("moderated_at", LocalDateTime.class),
                List.of()
        );
    }

    public record UploadedMedia(String url, String mediaType) {}
    public record CreateMediaInput(String url, String mediaType) {}
    private record CreatedReviewRef(Long id, LocalDateTime createdAt) {}
}
