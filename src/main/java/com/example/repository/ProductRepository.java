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
