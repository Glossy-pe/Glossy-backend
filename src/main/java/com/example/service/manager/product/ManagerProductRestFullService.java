package com.example.service.manager.product;

import com.example.dto.admin.response.page.PageResponse;
import com.example.dto.manager.response.images.ManagerProductImageResponse;
import com.example.dto.manager.response.product.ManagerProductPickerResponse;
import com.example.dto.manager.response.product.ManagerProductResponseFull;
import com.example.dto.manager.response.product.ManagerProductSummaryResponse;
import com.example.dto.manager.response.variant.ManagerVariantResponseFull;
import com.example.entity.Product;
import com.example.mapper.manager.ManagerProductImageMapper;
import com.example.mapper.manager.ManagerProductMapper;
import com.example.mapper.manager.ManagerVariantImageMapper;
import com.example.mapper.manager.ManagerVariantMapper;
import com.example.repository.BrandRepository;
import com.example.repository.ProductImageRepository;
import com.example.repository.ProductRepository;
import com.example.repository.VariantImageRepository;
import com.example.repository.VariantRepository;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.r2dbc.core.DatabaseClient;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

@Service
public class ManagerProductRestFullService {

    @Autowired
    private ProductRepository productRepository;

    @Autowired
    private BrandRepository brandRepository;

    @Autowired
    private VariantRepository variantRepository;

    @Autowired
    private VariantImageRepository variantImageRepository;

    @Autowired
    private ProductImageRepository productImageRepository;

    @Autowired
    private ManagerProductImageMapper productImageMapper;

    @Autowired
    private ManagerProductMapper productMapper;
    @Autowired
    private ManagerVariantMapper variantMapper;
    @Autowired
    private ManagerVariantImageMapper variantImageMapper;

    @Autowired
    private DatabaseClient databaseClient;

    public Mono<PageResponse<ManagerProductSummaryResponse>> getProductSummaries(
            int page, int size, Long categoryId, String query, String sort, Boolean missingBoxConfig, String templateFilter,
            List<Long> brandIds, BigDecimal minPrice, BigDecimal maxPrice, List<Long> facetIds, Boolean active) {
        int safePage = Math.max(page, 0);
        int safeSize = Math.min(Math.max(size, 1), 60);
        long offset = (long) safePage * safeSize;
        String trimmedQuery = query != null ? query.trim() : "";
        boolean hasQuery = !trimmedQuery.isEmpty();
        List<Long> safeBrandIds = brandIds != null
                ? brandIds.stream().filter(id -> id != null && id > 0).distinct().toList()
                : List.of();
        List<Long> safeFacetIds = facetIds != null
                ? facetIds.stream().filter(id -> id != null && id > 0).distinct().toList()
                : List.of();

        StringBuilder where = new StringBuilder(" WHERE COALESCE(p.deleted, false) = false ");
        if (categoryId != null) {
            where.append(" AND p.category_id = :categoryId ");
        }
        if (active != null) {
            where.append(" AND COALESCE(p.active, false) = :active ");
        }
        if (!safeBrandIds.isEmpty()) {
            where.append(" AND p.brand_id IN (:brandIds) ");
        }
        if (minPrice != null) {
            where.append("""
                     AND EXISTS (
                         SELECT 1 FROM product_variant pv_min
                         WHERE pv_min.product_id = p.id
                           AND COALESCE(pv_min.deleted, false) = false
                           AND pv_min.price >= :minPrice
                     )
                    """);
        }
        if (maxPrice != null) {
            where.append("""
                     AND EXISTS (
                         SELECT 1 FROM product_variant pv_max
                         WHERE pv_max.product_id = p.id
                           AND COALESCE(pv_max.deleted, false) = false
                           AND pv_max.price <= :maxPrice
                     )
                    """);
        }
        if (!safeFacetIds.isEmpty()) {
            where.append("""
                     AND (
                         SELECT COUNT(DISTINCT pfv.facet_value_id)
                         FROM product_facet_value pfv
                         WHERE pfv.product_id = p.id
                           AND pfv.facet_value_id IN (:facetIds)
                     ) = :facetCount
                    """);
        }
        if (Boolean.TRUE.equals(missingBoxConfig)) {
            where.append("""
                     AND NOT EXISTS (
                         SELECT 1 FROM box_presentation bp
                         WHERE bp.product_id = p.id
                           AND bp.total_units IS NOT NULL AND bp.total_units > 0
                           AND bp.cost_per_box IS NOT NULL
                     )
                    """);
        }
        if ("with".equalsIgnoreCase(templateFilter)) {
            where.append(" AND EXISTS (SELECT 1 FROM sale_template st WHERE st.product_id = p.id) ");
        } else if ("without".equalsIgnoreCase(templateFilter)) {
            where.append(" AND NOT EXISTS (SELECT 1 FROM sale_template st WHERE st.product_id = p.id) ");
        }
        if (hasQuery) {
            where.append("""
                     AND (
                         LOWER(COALESCE(p.name, '')) LIKE :qPattern
                         OR LOWER(COALESCE(p.label, '')) LIKE :qPattern
                         OR CAST(p.id AS TEXT) = :qExact
                         OR EXISTS (
                             SELECT 1 FROM brand b2
                             WHERE b2.id = p.brand_id
                               AND LOWER(COALESCE(b2.name, '')) LIKE :qPattern
                         )
                         OR EXISTS (
                             SELECT 1 FROM product_variant pv2
                             WHERE pv2.product_id = p.id
                               AND COALESCE(pv2.deleted, false) = false
                               AND LOWER(COALESCE(pv2.tone_name, '')) LIKE :qPattern
                         )
                     )
                    """);
        }

        String orderBy = switch (sort != null ? sort : "") {
            case "newest"     -> " ORDER BY p.created_at DESC NULLS LAST, p.id DESC ";
            case "oldest"     -> " ORDER BY p.created_at ASC NULLS LAST, p.id ASC ";
            case "price_asc"  -> " ORDER BY vs.min_price ASC NULLS LAST, p.id ASC ";
            case "price_desc" -> " ORDER BY vs.max_price DESC NULLS LAST, p.id ASC ";
            case "stock_asc"  -> " ORDER BY COALESCE(vs.total_stock, 0) ASC, p.id ASC ";
            case "stock_desc" -> " ORDER BY COALESCE(vs.total_stock, 0) DESC, p.id ASC ";
            default           -> " ORDER BY p.id DESC ";
        };

        String countSql = "SELECT COUNT(*) AS total FROM product p " + where;

        String dataSql = """
                SELECT
                    p.id,
                    p.name,
                    p.description,
                    p.label,
                    p.active,
                    p.category_id,
                    (
                        SELECT pi.url
                        FROM product_image pi
                        WHERE pi.product_id = p.id
                        ORDER BY COALESCE(pi.main_image, false) DESC, COALESCE(pi.position, 999999) ASC, pi.id ASC
                        LIMIT 1
                    ) AS main_image_url,
                    vs.min_price,
                    COALESCE(vs.total_stock, 0) AS total_stock,
                    COALESCE(vs.variant_count, 0) AS variant_count
                FROM product p
                LEFT JOIN (
                    SELECT
                        pv.product_id,
                        MIN(pv.price) AS min_price,
                        MAX(pv.price) AS max_price,
                        COALESCE(SUM(pv.stock), 0) AS total_stock,
                        COUNT(*) AS variant_count
                    FROM product_variant pv
                    WHERE COALESCE(pv.deleted, false) = false
                    GROUP BY pv.product_id
                ) vs ON vs.product_id = p.id
                """ + where + orderBy + " LIMIT :limit OFFSET :offset ";

        DatabaseClient.GenericExecuteSpec countSpec = databaseClient.sql(countSql);
        DatabaseClient.GenericExecuteSpec dataSpec = databaseClient.sql(dataSql)
                .bind("limit", safeSize)
                .bind("offset", offset);

        if (categoryId != null) {
            countSpec = countSpec.bind("categoryId", categoryId);
            dataSpec = dataSpec.bind("categoryId", categoryId);
        }
        if (active != null) {
            countSpec = countSpec.bind("active", active);
            dataSpec = dataSpec.bind("active", active);
        }
        if (!safeBrandIds.isEmpty()) {
            countSpec = countSpec.bind("brandIds", safeBrandIds);
            dataSpec = dataSpec.bind("brandIds", safeBrandIds);
        }
        if (minPrice != null) {
            countSpec = countSpec.bind("minPrice", minPrice);
            dataSpec = dataSpec.bind("minPrice", minPrice);
        }
        if (maxPrice != null) {
            countSpec = countSpec.bind("maxPrice", maxPrice);
            dataSpec = dataSpec.bind("maxPrice", maxPrice);
        }
        if (!safeFacetIds.isEmpty()) {
            countSpec = countSpec.bind("facetIds", safeFacetIds).bind("facetCount", safeFacetIds.size());
            dataSpec = dataSpec.bind("facetIds", safeFacetIds).bind("facetCount", safeFacetIds.size());
        }
        if (hasQuery) {
            String pattern = "%" + trimmedQuery.toLowerCase() + "%";
            countSpec = countSpec.bind("qPattern", pattern).bind("qExact", trimmedQuery);
            dataSpec = dataSpec.bind("qPattern", pattern).bind("qExact", trimmedQuery);
        }

        Mono<Long> totalMono = countSpec
                .map((row, meta) -> {
                    Number n = row.get("total", Number.class);
                    return n != null ? n.longValue() : 0L;
                })
                .one()
                .defaultIfEmpty(0L);

        Mono<List<ManagerProductSummaryResponse>> itemsMono = dataSpec
                .map((row, meta) -> {
                    Number totalStockNum = row.get("total_stock", Number.class);
                    Number variantCountNum = row.get("variant_count", Number.class);
                    return ManagerProductSummaryResponse.builder()
                            .id(row.get("id", Long.class))
                            .name(row.get("name", String.class))
                            .description(row.get("description", String.class))
                            .label(row.get("label", String.class))
                            .active(Boolean.TRUE.equals(row.get("active", Boolean.class)))
                            .categoryId(row.get("category_id", Long.class))
                            .mainImageUrl(row.get("main_image_url", String.class))
                            .minPrice(row.get("min_price", BigDecimal.class))
                            .totalStock(totalStockNum != null ? totalStockNum.intValue() : 0)
                            .variantCount(variantCountNum != null ? variantCountNum.intValue() : 0)
                            .build();
                })
                .all()
                .collectList();

        return Mono.zip(totalMono, itemsMono)
                .map(tuple -> PageResponse.of(tuple.getT2(), safePage, safeSize, tuple.getT1()));
    }

    public Mono<ManagerProductResponseFull> getProductByIdFull(Long id) {
        return productRepository.findById(id)
                .flatMap(product ->
                        Mono.zip(
                                resolveImages(product.getId()),
                                resolveVariants(product.getId())
                        ).map(tuple -> {
                            ManagerProductResponseFull response = productMapper.toResponseFull(product);
                            response.setImages(tuple.getT1());
                            response.setVariants(tuple.getT2());
                            return response;
                        })
                );
    }

    public Mono<PageResponse<ManagerProductResponseFull>> getAllProductsFull(
            Pageable pageable, Long categoryId, String sort) {

        Mono<Long> totalMono = (categoryId != null)
                ? productRepository.countByCategoryId(categoryId)
                : productRepository.count();

        int limit = pageable.getPageSize();
        long offset = pageable.getOffset();

        Flux<Product> productsFlux = resolveProductsFlux(categoryId, sort, limit, offset);

        return totalMono.flatMap(total ->
                productsFlux
                        .flatMapSequential(product ->
                                Mono.zip(
                                        resolveImages(product.getId()),
                                        resolveVariants(product.getId())
                                ).map(tuple -> {
                                    ManagerProductResponseFull response = productMapper.toResponseFull(product);
                                    response.setImages(tuple.getT1());
                                    response.setVariants(tuple.getT2());
                                    return response;
                                })
                        )
                        .collectList()
                        .map(products -> PageResponse.of(products, pageable.getPageNumber(), pageable.getPageSize(), total))
        );
    }

    private Flux<Product> resolveProductsFlux(Long categoryId, String sort, int limit, long offset) {
        if (categoryId != null) {
            return switch (sort != null ? sort : "") {
                case "newest"     -> productRepository.findAllByCategoryOrderByNewest(categoryId, limit, offset);
                case "oldest"     -> productRepository.findAllByCategoryOrderByOldest(categoryId, limit, offset);
                case "price_asc"  -> productRepository.findAllByCategoryOrderByPriceAsc(categoryId, limit, offset);
                case "price_desc" -> productRepository.findAllByCategoryOrderByPriceDesc(categoryId, limit, offset);
                default           -> productRepository.findAllByCategoryId(categoryId, PageRequest.of(
                        (int) (offset / limit), limit));
            };
        } else {
            return switch (sort != null ? sort : "") {
                case "newest"     -> productRepository.findAllOrderByNewest(limit, offset);
                case "oldest"     -> productRepository.findAllOrderByOldest(limit, offset);
                case "price_asc"  -> productRepository.findAllOrderByPriceAsc(limit, offset);
                case "price_desc" -> productRepository.findAllOrderByPriceDesc(limit, offset);
                default           -> productRepository.findAllBy(PageRequest.of((int) (offset / limit), limit));
            };
        }
    }
    public Flux<ManagerProductResponseFull> searchProductsFull(String query, Long categoryId, Long brandId) {
        String q = query != null ? query.trim() : "";
        if (q.isEmpty()) {
            return getRecentOrderedProductsFull(brandId, 8);
        }

        return productRepository.searchByProductOrVariant(q, categoryId, brandId, 20)
                .flatMapSequential(this::enrichProductFull);
    }

    public Flux<ManagerProductResponseFull> getRecentOrderedProductsFull(Long brandId, int limit) {
        int safeLimit = Math.min(Math.max(limit, 1), 20);
        return productRepository.findRecentlyOrderedProducts(brandId, safeLimit)
                .flatMapSequential(this::enrichProductFull);
    }

    public Mono<List<ManagerProductPickerResponse>> searchProductsForPicker(String query, Long brandId, Long categoryId, int limit) {
        String q = query != null ? query.trim() : "";
        boolean hasQuery = !q.isEmpty();
        int safeLimit = Math.min(Math.max(limit, 1), hasQuery ? 25 : 12);

        String brandFilter = (brandId == null)
                ? ""
                : (brandId == 0L ? " AND p.brand_id IS NULL " : " AND p.brand_id = :brandId ");
        String categoryFilter = (categoryId == null)
                ? ""
                : " AND p.category_id = :categoryId ";

        String productsSql;
        if (hasQuery) {
            productsSql = """
                    SELECT
                        p.id,
                        p.name,
                        COALESCE(b.name, 'Genérica') AS brand_name,
                        (
                            SELECT pi.url
                            FROM product_image pi
                            WHERE pi.product_id = p.id
                            ORDER BY COALESCE(pi.main_image, false) DESC, COALESCE(pi.position, 999999) ASC, pi.id ASC
                            LIMIT 1
                        ) AS main_image_url
                    FROM product p
                    LEFT JOIN brand b ON b.id = p.brand_id
                    WHERE COALESCE(p.deleted, false) = false
                    """ + brandFilter + categoryFilter + """
                      AND (
                          LOWER(COALESCE(p.name, '')) LIKE :qPattern
                          OR EXISTS (
                              SELECT 1 FROM product_variant pv
                              WHERE pv.product_id = p.id
                                AND COALESCE(pv.deleted, false) = false
                                AND LOWER(COALESCE(pv.tone_name, '')) LIKE :qPattern
                          )
                      )
                    ORDER BY p.name ASC
                    LIMIT :limit
                    """;
        } else {
            productsSql = """
                    SELECT
                        p.id,
                        p.name,
                        COALESCE(b.name, 'Genérica') AS brand_name,
                        (
                            SELECT pi.url
                            FROM product_image pi
                            WHERE pi.product_id = p.id
                            ORDER BY COALESCE(pi.main_image, false) DESC, COALESCE(pi.position, 999999) ASC, pi.id ASC
                            LIMIT 1
                        ) AS main_image_url
                    FROM product p
                    LEFT JOIN brand b ON b.id = p.brand_id
                    LEFT JOIN (
                        SELECT pv.product_id, MAX(oi.id) AS last_order_item_id
                        FROM order_item oi
                        INNER JOIN product_variant pv ON pv.id = oi.product_variant_id
                        GROUP BY pv.product_id
                    ) recent ON recent.product_id = p.id
                    WHERE COALESCE(p.deleted, false) = false
                    """ + brandFilter + categoryFilter + """
                    ORDER BY recent.last_order_item_id DESC NULLS LAST, p.id DESC
                    LIMIT :limit
                    """;
        }

        DatabaseClient.GenericExecuteSpec spec = databaseClient.sql(productsSql)
                .bind("limit", safeLimit);
        if (brandId != null && brandId != 0L) {
            spec = spec.bind("brandId", brandId);
        }
        if (categoryId != null) {
            spec = spec.bind("categoryId", categoryId);
        }
        if (hasQuery) {
            spec = spec.bind("qPattern", "%" + q.toLowerCase() + "%");
        }

        return spec.map((row, meta) -> ManagerProductPickerResponse.builder()
                        .id(row.get("id", Long.class))
                        .name(row.get("name", String.class))
                        .brandName(row.get("brand_name", String.class))
                        .mainImageUrl(row.get("main_image_url", String.class))
                        .variants(new ArrayList<>())
                        .build())
                .all()
                .collectList()
                .flatMap(products -> {
                    if (products.isEmpty()) {
                        return Mono.just(products);
                    }
                    List<Long> productIds = products.stream().map(ManagerProductPickerResponse::getId).toList();
                    return fetchVariantsGroupedByProductId(productIds)
                            .map(grouped -> {
                                for (ManagerProductPickerResponse p : products) {
                                    p.setVariants(grouped.getOrDefault(p.getId(), Collections.emptyList()));
                                }
                                return products;
                            });
                });
    }

    public Mono<Map<Long, List<ManagerProductPickerResponse.VariantOption>>> getVariantsByProductIdsBatch(List<Long> productIds) {
        if (productIds == null || productIds.isEmpty()) {
            return Mono.just(Collections.emptyMap());
        }
        List<Long> distinctIds = productIds.stream().filter(id -> id != null && id > 0).distinct().limit(100).toList();
        if (distinctIds.isEmpty()) {
            return Mono.just(Collections.emptyMap());
        }
        return fetchVariantsGroupedByProductId(distinctIds);
    }

    private Mono<Map<Long, List<ManagerProductPickerResponse.VariantOption>>> fetchVariantsGroupedByProductId(List<Long> productIds) {
        String variantsSql = """
                SELECT
                    pv.id,
                    pv.product_id,
                    pv.tone_name,
                    pv.tone_code,
                    pv.price,
                    pv.stock,
                    pv.position,
                    pv.active
                FROM product_variant pv
                WHERE pv.product_id IN (:productIds)
                  AND COALESCE(pv.deleted, false) = false
                ORDER BY pv.product_id ASC, COALESCE(pv.position, 999999) ASC, pv.id ASC
                """;

        return databaseClient.sql(variantsSql)
                .bind("productIds", productIds)
                .map((row, meta) -> {
                    Number stockNum = row.get("stock", Number.class);
                    Number posNum = row.get("position", Number.class);
                    return ManagerProductPickerResponse.VariantOption.builder()
                            .id(row.get("id", Long.class))
                            .productId(row.get("product_id", Long.class))
                            .toneName(row.get("tone_name", String.class))
                            .toneCode(row.get("tone_code", String.class))
                            .price(row.get("price", BigDecimal.class))
                            .stock(stockNum != null ? stockNum.intValue() : 0)
                            .position(posNum != null ? posNum.intValue() : 0)
                            .active(Boolean.TRUE.equals(row.get("active", Boolean.class)))
                            .build();
                })
                .all()
                .collectList()
                .map(list -> {
                    Map<Long, List<ManagerProductPickerResponse.VariantOption>> grouped = new LinkedHashMap<>();
                    for (ManagerProductPickerResponse.VariantOption v : list) {
                        grouped.computeIfAbsent(v.getProductId(), k -> new ArrayList<>()).add(v);
                    }
                    return grouped;
                });
    }

    private Mono<ManagerProductResponseFull> enrichProductFull(Product product) {
        Mono<String> brandNameMono = (product.getBrandId() == null)
                ? Mono.just("Genérica")
                : brandRepository.findById(product.getBrandId())
                        .map(b -> b.getName() != null ? b.getName() : "Genérica")
                        .defaultIfEmpty("Genérica");

        return Mono.zip(resolveImages(product.getId()), resolveVariants(product.getId()), brandNameMono)
                .map(tuple -> {
                    ManagerProductResponseFull r = productMapper.toResponseFull(product);
                    r.setImages(tuple.getT1());
                    r.setVariants(tuple.getT2());
                    r.setBrandName(tuple.getT3());
                    return r;
                });
    }

    // ── Helpers privados, reutilizados por los 3 métodos públicos ─────

    private Mono<List<ManagerProductImageResponse>> resolveImages(Long productId) {
        return productImageRepository.findByProductId(productId)
                .map(productImageMapper::toResponse)
                .collectList();
    }

    private Mono<List<ManagerVariantResponseFull>> resolveVariants(Long productId) {
        return variantRepository.findByProductId(productId)
                .flatMap(variant ->
                        variantImageRepository.findByProductVariantId(variant.getId())
                                .map(variantImageMapper::toResponse)
                                .collectList()
                                .map(images -> {
                                    ManagerVariantResponseFull variantResponse = variantMapper.toResponseFull(variant);
                                    variantResponse.setImages(images);
                                    return variantResponse;
                                })
                )
                .collectList();
    }
}