package com.example.repository;

import org.springframework.data.domain.Pageable;
import org.springframework.data.r2dbc.repository.Query;
import org.springframework.data.repository.reactive.ReactiveCrudRepository;

import com.example.entity.Product;

import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.util.List;

public interface ProductRepository extends ReactiveCrudRepository<Product, Long> {

    // ── Manager: ve todo ──────────────────────────────
    Flux<Product> findAllBy(Pageable pageable);
    Flux<Product> findAllByIdIn(List<Long> ids);
    Flux<Product> findTop5ByNameContainingIgnoreCase(String name);
    Flux<Product> findAllByCategoryId(Long categoryId, Pageable pageable);
    Mono<Long> countByCategoryId(Long categoryId);
    Flux<Product> findByNameContainingIgnoreCaseAndCategoryId(String name, Long categoryId);

    // ── Guest: solo active=true y con al menos 1 variante con stock>0 ──

    @Query("""
        SELECT p.* FROM product p
        WHERE p.active = true
        AND EXISTS (
            SELECT 1 FROM product_variant pv
            WHERE pv.product_id = p.id AND pv.stock > 0 AND pv.deleted = false
        )
        ORDER BY p.id
        LIMIT :limit OFFSET :offset
        """)
    Flux<Product> findAllVisibleForGuest(int limit, long offset);

    @Query("""
        SELECT COUNT(*) FROM product p
        WHERE p.active = true
        AND EXISTS (
            SELECT 1 FROM product_variant pv
            WHERE pv.product_id = p.id AND pv.stock > 0 AND pv.deleted = false
        )
        """)
    Mono<Long> countVisibleForGuest();

    @Query("""
        SELECT p.* FROM product p
        WHERE p.active = true
        AND p.category_id = :categoryId
        AND EXISTS (
            SELECT 1 FROM product_variant pv
            WHERE pv.product_id = p.id AND pv.stock > 0 AND pv.deleted = false
        )
        ORDER BY p.id
        LIMIT :limit OFFSET :offset
        """)
    Flux<Product> findAllVisibleForGuestByCategory(Long categoryId, int limit, long offset);

    @Query("""
        SELECT COUNT(*) FROM product p
        WHERE p.active = true
        AND p.category_id = :categoryId
        AND EXISTS (
            SELECT 1 FROM product_variant pv
            WHERE pv.product_id = p.id AND pv.stock > 0 AND pv.deleted = false
        )
        """)
    Mono<Long> countVisibleForGuestByCategory(Long categoryId);

    @Query("""
        SELECT p.* FROM product p
        WHERE p.active = true
        AND LOWER(p.name) LIKE LOWER(CONCAT('%', :name, '%'))
        AND EXISTS (
            SELECT 1 FROM product_variant pv
            WHERE pv.product_id = p.id AND pv.stock > 0 AND pv.deleted = false
        )
        """)
    Flux<Product> findVisibleForGuestByNameContaining(String name);

    @Query("""
        SELECT p.* FROM product p
        WHERE p.active = true
        AND p.category_id = :categoryId
        AND LOWER(p.name) LIKE LOWER(CONCAT('%', :name, '%'))
        AND EXISTS (
            SELECT 1 FROM product_variant pv
            WHERE pv.product_id = p.id AND pv.stock > 0 AND pv.deleted = false
        )
        """)
    Flux<Product> findVisibleForGuestByNameContainingAndCategory(String name, Long categoryId);

    // ── Ordenamiento por fecha ──────────────────────────────────────────

    @Query("""
    SELECT p.* FROM product p
    WHERE p.active = true
    AND EXISTS (
        SELECT 1 FROM product_variant pv
        WHERE pv.product_id = p.id AND pv.stock > 0 AND pv.deleted = false
    )
    ORDER BY p.created_at DESC, p.id DESC
    LIMIT :limit OFFSET :offset
    """)
    Flux<Product> findAllVisibleForGuestOrderByNewest(int limit, long offset);

    @Query("""
    SELECT p.* FROM product p
    WHERE p.active = true
    AND EXISTS (
        SELECT 1 FROM product_variant pv
        WHERE pv.product_id = p.id AND pv.stock > 0 AND pv.deleted = false
    )
    ORDER BY p.created_at ASC, p.id ASC
    LIMIT :limit OFFSET :offset
    """)
    Flux<Product> findAllVisibleForGuestOrderByOldest(int limit, long offset);

    @Query("""
    SELECT p.* FROM product p
    WHERE p.active = true
    AND p.category_id = :categoryId
    AND EXISTS (
        SELECT 1 FROM product_variant pv
        WHERE pv.product_id = p.id AND pv.stock > 0 AND pv.deleted = false
    )
    ORDER BY p.created_at DESC, p.id DESC
    LIMIT :limit OFFSET :offset
    """)
    Flux<Product> findAllVisibleForGuestByCategoryOrderByNewest(Long categoryId, int limit, long offset);

    @Query("""
    SELECT p.* FROM product p
    WHERE p.active = true
    AND p.category_id = :categoryId
    AND EXISTS (
        SELECT 1 FROM product_variant pv
        WHERE pv.product_id = p.id AND pv.stock > 0 AND pv.deleted = false
    )
    ORDER BY p.created_at ASC, p.id ASC
    LIMIT :limit OFFSET :offset
    """)
    Flux<Product> findAllVisibleForGuestByCategoryOrderByOldest(Long categoryId, int limit, long offset);

// ── Ordenamiento por precio (variante más barata / más cara) ────────

    @Query("""
    SELECT p.* FROM product p
    WHERE p.active = true
    AND EXISTS (
        SELECT 1 FROM product_variant pv
        WHERE pv.product_id = p.id AND pv.stock > 0 AND pv.deleted = false
    )
    ORDER BY (
        SELECT MIN(pv.price) FROM product_variant pv
        WHERE pv.product_id = p.id AND pv.stock > 0 AND pv.deleted = false
    ) ASC, p.id ASC
    LIMIT :limit OFFSET :offset
    """)
    Flux<Product> findAllVisibleForGuestOrderByPriceAsc(int limit, long offset);

    @Query("""
    SELECT p.* FROM product p
    WHERE p.active = true
    AND EXISTS (
        SELECT 1 FROM product_variant pv
        WHERE pv.product_id = p.id AND pv.stock > 0 AND pv.deleted = false
    )
    ORDER BY (
        SELECT MAX(pv.price) FROM product_variant pv
        WHERE pv.product_id = p.id AND pv.stock > 0 AND pv.deleted = false
    ) DESC, p.id ASC
    LIMIT :limit OFFSET :offset
    """)
    Flux<Product> findAllVisibleForGuestOrderByPriceDesc(int limit, long offset);

    @Query("""
    SELECT p.* FROM product p
    WHERE p.active = true
    AND p.category_id = :categoryId
    AND EXISTS (
        SELECT 1 FROM product_variant pv
        WHERE pv.product_id = p.id AND pv.stock > 0 AND pv.deleted = false
    )
    ORDER BY (
        SELECT MIN(pv.price) FROM product_variant pv
        WHERE pv.product_id = p.id AND pv.stock > 0 AND pv.deleted = false
    ) ASC, p.id ASC
    LIMIT :limit OFFSET :offset
    """)
    Flux<Product> findAllVisibleForGuestByCategoryOrderByPriceAsc(Long categoryId, int limit, long offset);

    @Query("""
    SELECT p.* FROM product p
    WHERE p.active = true
    AND p.category_id = :categoryId
    AND EXISTS (
        SELECT 1 FROM product_variant pv
        WHERE pv.product_id = p.id AND pv.stock > 0 AND pv.deleted = false
    )
    ORDER BY (
        SELECT MAX(pv.price) FROM product_variant pv
        WHERE pv.product_id = p.id AND pv.stock > 0 AND pv.deleted = false
    ) DESC, p.id ASC
    LIMIT :limit OFFSET :offset
    """)
    Flux<Product> findAllVisibleForGuestByCategoryOrderByPriceDesc(Long categoryId, int limit, long offset);

    // ── Manager: ordenamiento por fecha ──────────────────────────────

    @Query("""
        SELECT p.* FROM product p
        ORDER BY p.created_at DESC, p.id DESC
        LIMIT :limit OFFSET :offset
        """)
    Flux<Product> findAllOrderByNewest(int limit, long offset);

    @Query("""
        SELECT p.* FROM product p
        ORDER BY p.created_at ASC, p.id ASC
        LIMIT :limit OFFSET :offset
        """)
    Flux<Product> findAllOrderByOldest(int limit, long offset);

    @Query("""
        SELECT p.* FROM product p
        WHERE p.category_id = :categoryId
        ORDER BY p.created_at DESC, p.id DESC
        LIMIT :limit OFFSET :offset
        """)
    Flux<Product> findAllByCategoryOrderByNewest(Long categoryId, int limit, long offset);

    @Query("""
        SELECT p.* FROM product p
        WHERE p.category_id = :categoryId
        ORDER BY p.created_at ASC, p.id ASC
        LIMIT :limit OFFSET :offset
        """)
    Flux<Product> findAllByCategoryOrderByOldest(Long categoryId, int limit, long offset);

    // ── Manager: ordenamiento por precio (variante más barata/cara) ──

    @Query("""
        SELECT p.* FROM product p
        ORDER BY (
            SELECT MIN(pv.price) FROM product_variant pv
            WHERE pv.product_id = p.id AND pv.deleted = false
        ) ASC, p.id ASC
        LIMIT :limit OFFSET :offset
        """)
    Flux<Product> findAllOrderByPriceAsc(int limit, long offset);

    @Query("""
        SELECT p.* FROM product p
        ORDER BY (
            SELECT MAX(pv.price) FROM product_variant pv
            WHERE pv.product_id = p.id AND pv.deleted = false
        ) DESC, p.id ASC
        LIMIT :limit OFFSET :offset
        """)
    Flux<Product> findAllOrderByPriceDesc(int limit, long offset);

    @Query("""
        SELECT p.* FROM product p
        WHERE p.category_id = :categoryId
        ORDER BY (
            SELECT MIN(pv.price) FROM product_variant pv
            WHERE pv.product_id = p.id AND pv.deleted = false
        ) ASC, p.id ASC
        LIMIT :limit OFFSET :offset
        """)
    Flux<Product> findAllByCategoryOrderByPriceAsc(Long categoryId, int limit, long offset);

    @Query("""
        SELECT p.* FROM product p
        WHERE p.category_id = :categoryId
        ORDER BY (
            SELECT MAX(pv.price) FROM product_variant pv
            WHERE pv.product_id = p.id AND pv.deleted = false
        ) DESC, p.id ASC
        LIMIT :limit OFFSET :offset
        """)
    Flux<Product> findAllByCategoryOrderByPriceDesc(Long categoryId, int limit, long offset);

    Flux<Product> findByNameContainingIgnoreCaseOrderByNameAsc(String name);
    Flux<Product> findByNameContainingIgnoreCaseAndCategoryIdOrderByNameAsc(String name, Long categoryId);

    Flux<Product> findByBrandIdOrderByNameAsc(Long brandId);
    Mono<Long> countByBrandId(Long brandId);

    @Query("""
        SELECT p.*
        FROM product p
        LEFT JOIN (
            SELECT pv.product_id, MAX(oi.id) AS last_order_item_id
            FROM order_item oi
            INNER JOIN product_variant pv ON pv.id = oi.product_variant_id
            GROUP BY pv.product_id
        ) recent ON recent.product_id = p.id
        WHERE p.deleted = false
          AND (:brandId IS NULL OR (:brandId = 0 AND p.brand_id IS NULL) OR p.brand_id = :brandId)
        ORDER BY recent.last_order_item_id DESC NULLS LAST, p.id DESC
        LIMIT :limit
        """)
    Flux<Product> findRecentlyOrderedProducts(Long brandId, int limit);

    @Query("""
        SELECT p.*
        FROM product p
        WHERE p.deleted = false
          AND (:categoryId IS NULL OR p.category_id = :categoryId)
          AND (:brandId IS NULL OR (:brandId = 0 AND p.brand_id IS NULL) OR p.brand_id = :brandId)
          AND (
              LOWER(p.name) LIKE LOWER(CONCAT('%', :q, '%'))
              OR EXISTS (
                  SELECT 1 FROM product_variant pv
                  WHERE pv.product_id = p.id
                    AND pv.deleted = false
                    AND LOWER(COALESCE(pv.tone_name, '')) LIKE LOWER(CONCAT('%', :q, '%'))
              )
          )
        ORDER BY p.name ASC
        LIMIT :limit
        """)
    Flux<Product> searchByProductOrVariant(String q, Long categoryId, Long brandId, int limit);

    // ── Wholesaler: visibles + con al menos 1 plantilla de venta activa ──

    @Query("""
        SELECT p.* FROM product p
        WHERE p.active = true
        AND EXISTS (
            SELECT 1 FROM sale_template st
            WHERE st.product_id = p.id AND st.active = true
            AND NOT EXISTS (
                SELECT 1 FROM sale_template_item sti
                LEFT JOIN product_variant pv ON pv.id = sti.variant_id
                WHERE sti.template_id = st.id
                AND (pv.id IS NULL OR pv.deleted = true OR pv.stock < sti.quantity)
            )
        )
        ORDER BY p.created_at DESC, p.id DESC
        LIMIT :limit OFFSET :offset
        """)
    Flux<Product> findWholesaleVisible(int limit, long offset);

    @Query("""
        SELECT COUNT(*) FROM product p
        WHERE p.active = true
        AND EXISTS (
            SELECT 1 FROM sale_template st
            WHERE st.product_id = p.id AND st.active = true
            AND NOT EXISTS (
                SELECT 1 FROM sale_template_item sti
                LEFT JOIN product_variant pv ON pv.id = sti.variant_id
                WHERE sti.template_id = st.id
                AND (pv.id IS NULL OR pv.deleted = true OR pv.stock < sti.quantity)
            )
        )
        """)
    Mono<Long> countWholesaleVisible();
}
