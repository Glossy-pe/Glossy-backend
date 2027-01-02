package com.example.service.guest.product;

import com.example.dto.admin.response.page.PageResponse;
import com.example.dto.guest.response.image.GuestProductImageResponse;
import com.example.dto.guest.response.product.GuestProductResponseFull;
import com.example.dto.guest.response.variant.GuestVariantResponseFull;
import com.example.dto.manager.response.sales.ManagerSaleTemplateResponse;
import com.example.entity.Product;
import com.example.mapper.guest.GuestProductImageMapper;
import com.example.mapper.guest.GuestProductMapper;
import com.example.mapper.guest.GuestVariantImageMapper;
import com.example.mapper.guest.GuestVariantMapper;
import com.example.repository.ProductImageRepository;
import com.example.repository.ProductRepository;
import com.example.repository.VariantImageRepository;
import com.example.repository.VariantRepository;
import com.example.service.discount.DiscountCampaignService;
import com.example.service.manager.sale.ManagerSaleTemplateService;
import com.example.service.manager.product.ManagerProductFacetService;
import com.example.service.review.ProductReviewService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Pageable;
import org.springframework.r2dbc.core.DatabaseClient;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

@Service
public class GuestProductRestFullService {
    @Autowired
    private ProductRepository productRepository;

    @Autowired
    private ManagerProductFacetService facetService;

    @Autowired
    private ProductReviewService reviewService;

    @Autowired
    private ManagerSaleTemplateService saleTemplateService;

    @Autowired
    private VariantRepository variantRepository;

    @Autowired
    private VariantImageRepository variantImageRepository;

    @Autowired
    private ProductImageRepository productImageRepository;

    @Autowired
    private GuestProductImageMapper productImageMapper;

    @Autowired
    private GuestProductMapper productMapper;
    @Autowired
    private GuestVariantMapper variantMapper;
    @Autowired
    private GuestVariantImageMapper variantImageMapper;

    @Autowired
    private DatabaseClient databaseClient;

    @Autowired
    private DiscountCampaignService discountCampaignService;

    public Mono<GuestProductResponseFull> getProductByIdFull(Long id) {
        return productRepository.findById(id)
                .flatMap(this::toWholesaleResponse);
    }

    public Mono<PageResponse<GuestProductResponseFull>> getAllProductsFull(
            Pageable pageable, Long categoryId, String sort) {

        Mono<Long> totalMono = (categoryId != null)
                ? productRepository.countVisibleForGuestByCategory(categoryId)
                : productRepository.countVisibleForGuest();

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
                                    GuestProductResponseFull response = productMapper.toResponseFull(product);
                                    response.setImages(tuple.getT1());
                                    response.setVariants(tuple.getT2());
                                    return response;
                                })
                        )
                        .collectList()
                        .map(products -> PageResponse.of(products, pageable.getPageNumber(), pageable.getPageSize(), total))
        );
    }

    public Mono<PageResponse<GuestProductResponseFull>> getAllProductsFull(
            Pageable pageable, Long categoryId, String sort, List<Long> facetIds) {
        return getAllProductsFull(pageable, categoryId, sort, facetIds, null, null, null, null);
    }

    public Mono<PageResponse<GuestProductResponseFull>> getAllProductsFull(
            Pageable pageable, Long categoryId, String sort,
            List<Long> facetIds, List<Long> brandIds,
            java.math.BigDecimal minPrice, java.math.BigDecimal maxPrice, Integer minRating) {
        boolean hasFacets = facetIds != null && !facetIds.isEmpty();
        boolean hasBrands = brandIds != null && !brandIds.isEmpty();
        boolean hasPrice = minPrice != null || maxPrice != null;
        boolean hasRating = minRating != null && minRating >= 1;
        if (!hasFacets && !hasBrands && !hasPrice && !hasRating) {
            return getAllProductsFull(pageable, categoryId, sort);
        }

        Mono<List<Long>> facetIdsMono = hasFacets ? facetService.findProductsMatching(facetIds) : Mono.just(List.of());
        Mono<List<Long>> ratingIdsMono = hasRating ? reviewService.findProductIdsByMinRating(minRating) : Mono.just(List.of());

        return Mono.zip(facetIdsMono, ratingIdsMono).flatMap(tuple -> {
            List<Long> matchedFacetIds = tuple.getT1();
            List<Long> matchedRatingIds = tuple.getT2();
            if ((hasFacets && matchedFacetIds.isEmpty()) || (hasRating && matchedRatingIds.isEmpty())) {
                return Mono.just(PageResponse.of(List.of(), pageable.getPageNumber(), pageable.getPageSize(), 0));
            }

            Flux<Product> source = hasFacets
                    ? productRepository.findAllByIdIn(matchedFacetIds)
                    : productRepository.findAll();

            return source
                    .filter(p -> Boolean.TRUE.equals(p.getActive()))
                    .filter(p -> categoryId == null || categoryId.equals(p.getCategoryId()))
                    .filter(p -> !hasBrands || (p.getBrandId() != null && brandIds.contains(p.getBrandId())))
                    .filter(p -> !hasRating || matchedRatingIds.contains(p.getId()))
                    .sort(Comparator.comparing(Product::getId))
                    .flatMapSequential(product -> Mono.zip(resolveImages(product.getId()), resolveVariants(product.getId()))
                            .map(t -> {
                                GuestProductResponseFull response = productMapper.toResponseFull(product);
                                response.setImages(t.getT1());
                                response.setVariants(t.getT2());
                                return response;
                            }))
                    .filter(product -> product.getVariants() != null && product.getVariants().stream()
                            .anyMatch(variant -> variant.getStock() > 0))
                    .filter(product -> matchesPriceRange(product, minPrice, maxPrice))
                    .collectList()
                    .map(all -> {
                        Comparator<GuestProductResponseFull> byId = Comparator.comparing(GuestProductResponseFull::getId);
                        if ("price_asc".equals(sort) || "price_desc".equals(sort)) {
                            Comparator<GuestProductResponseFull> byPrice = Comparator.comparing(this::minEffectivePrice);
                            all.sort("price_desc".equals(sort) ? byPrice.reversed() : byPrice);
                        } else if ("oldest".equals(sort)) {
                            all.sort(byId);
                        } else if ("newest".equals(sort)) {
                            all.sort(byId.reversed());
                        } else {
                            String daySeed = LocalDate.now(ZoneId.of("America/Lima")).toString();
                            all.sort(Comparator.comparingDouble((GuestProductResponseFull p) -> recommendedScore(p, daySeed)).reversed()
                                    .thenComparing(byId.reversed()));
                        }
                        int start = Math.min((int) pageable.getOffset(), all.size());
                        int end = Math.min(start + pageable.getPageSize(), all.size());
                        List<GuestProductResponseFull> content = all.subList(start, end);
                        return PageResponse.of(content, pageable.getPageNumber(), pageable.getPageSize(), all.size());
                    });
        });
    }

    private boolean matchesPriceRange(GuestProductResponseFull product, java.math.BigDecimal minPrice, java.math.BigDecimal maxPrice) {
        if (minPrice == null && maxPrice == null) return true;
        java.math.BigDecimal price = minEffectivePrice(product);
        if (minPrice != null && price.compareTo(minPrice) < 0) return false;
        if (maxPrice != null && price.compareTo(maxPrice) > 0) return false;
        return true;
    }

    private java.math.BigDecimal minEffectivePrice(GuestProductResponseFull product) {
        return product.getVariants().stream()
                .filter(v -> v.getStock() > 0)
                .map(GuestVariantResponseFull::getPrice)
                .filter(java.util.Objects::nonNull)
                .min(java.math.BigDecimal::compareTo)
                .orElse(java.math.BigDecimal.ZERO);
    }

    private Flux<Product> resolveProductsFlux(Long categoryId, String sort, int limit, long offset) {
        String normalizedSort = (sort == null || sort.isBlank()) ? "recommended" : sort;
        if ("recommended".equals(normalizedSort)) {
            return findVisibleForGuestRecommended(categoryId, limit, offset);
        }

        if (categoryId != null) {
            return switch (normalizedSort) {
                case "newest"     -> productRepository.findAllVisibleForGuestByCategoryOrderByNewest(categoryId, limit, offset);
                case "oldest"     -> productRepository.findAllVisibleForGuestByCategoryOrderByOldest(categoryId, limit, offset);
                case "price_asc"  -> productRepository.findAllVisibleForGuestByCategoryOrderByPriceAsc(categoryId, limit, offset);
                case "price_desc" -> productRepository.findAllVisibleForGuestByCategoryOrderByPriceDesc(categoryId, limit, offset);
                default           -> productRepository.findAllVisibleForGuestByCategory(categoryId, limit, offset);
            };
        } else {
            return switch (normalizedSort) {
                case "newest"     -> productRepository.findAllVisibleForGuestOrderByNewest(limit, offset);
                case "oldest"     -> productRepository.findAllVisibleForGuestOrderByOldest(limit, offset);
                case "price_asc"  -> productRepository.findAllVisibleForGuestOrderByPriceAsc(limit, offset);
                case "price_desc" -> productRepository.findAllVisibleForGuestOrderByPriceDesc(limit, offset);
                default           -> productRepository.findAllVisibleForGuest(limit, offset);
            };
        }
    }

    private Flux<Product> findVisibleForGuestRecommended(Long categoryId, int limit, long offset) {
        String daySeed = LocalDate.now(ZoneId.of("America/Lima")).toString();
        String categoryWhere = (categoryId != null) ? " AND p.category_id = :categoryId " : "";

        String sql = """
                SELECT p.id
                FROM product p
                INNER JOIN (
                    SELECT
                        pv.product_id,
                        COUNT(*) FILTER (WHERE pv.stock > 0) AS in_stock_variants,
                        BOOL_OR(
                            COALESCE(pv.discount_percent, 0) > 0
                            AND (pv.discount_start_at IS NULL OR pv.discount_start_at <= NOW())
                            AND (pv.discount_end_at IS NULL OR pv.discount_end_at >= NOW())
                        ) AS has_discount
                    FROM product_variant pv
                    WHERE COALESCE(pv.deleted, false) = false
                    GROUP BY pv.product_id
                    HAVING COUNT(*) FILTER (WHERE pv.stock > 0) > 0
                ) st ON st.product_id = p.id
                LEFT JOIN (
                    SELECT pv.product_id, COUNT(oi.id) AS order_count
                    FROM order_item oi
                    INNER JOIN product_variant pv ON pv.id = oi.product_variant_id
                    GROUP BY pv.product_id
                ) sales ON sales.product_id = p.id
                WHERE p.active = true
                  AND COALESCE(p.deleted, false) = false
                """ + categoryWhere + """
                ORDER BY (
                    ((('x' || SUBSTRING(MD5(CONCAT(:daySeed, ':glossy:', p.id)), 1, 8))::bit(32)::bigint & 2147483647)::double precision / 2147483647.0) * 0.85
                    + LEAST(LN(1 + COALESCE(sales.order_count, 0)) * 0.03, 0.08)
                    + CASE WHEN st.in_stock_variants >= 3 THEN 0.03 ELSE 0.0 END
                    + CASE WHEN st.has_discount THEN 0.06 ELSE 0.0 END
                ) DESC, p.id DESC
                LIMIT :limit OFFSET :offset
                """;

        DatabaseClient.GenericExecuteSpec spec = databaseClient.sql(sql)
                .bind("daySeed", daySeed)
                .bind("limit", limit)
                .bind("offset", offset);
        if (categoryId != null) {
            spec = spec.bind("categoryId", categoryId);
        }

        return spec.map((row, meta) -> row.get("id", Long.class))
                .all()
                .collectList()
                .flatMapMany(ids -> {
                    if (ids.isEmpty()) return Flux.empty();
                    return productRepository.findAllByIdIn(ids)
                            .collectMap(Product::getId)
                            .flatMapMany(byId -> Flux.fromIterable(ids)
                                    .mapNotNull(byId::get));
                });
    }

    private double recommendedScore(GuestProductResponseFull product, String daySeed) {
        long z = ((long) (daySeed + ":glossy:" + product.getId()).hashCode() << 32)
                ^ (product.getId() != null ? product.getId() * 0x9E3779B97F4A7C15L : 0L);
        // SplitMix64 avalanche so consecutive dates produce completely distinct daily permutations
        z = (z ^ (z >>> 30)) * 0xBF58476D1CE4E5B9L;
        z = (z ^ (z >>> 27)) * 0x94D049BB133111EBL;
        z = z ^ (z >>> 31);
        double dailyRandom = ((z >>> 11) * 0x1.0p-53);

        long inStockVariants = product.getVariants() == null ? 0 : product.getVariants().stream()
                .filter(v -> v.getStock() > 0)
                .count();
        boolean hasDiscount = product.getVariants() != null && product.getVariants().stream()
                .anyMatch(v -> v.getDiscountPercent() != null && v.getDiscountPercent().compareTo(java.math.BigDecimal.ZERO) > 0);
        return dailyRandom * 0.85 + (inStockVariants >= 3 ? 0.04 : 0.0) + (hasDiscount ? 0.08 : 0.0);
    }

    public Mono<GuestProductResponseFull> getById(Long productId) {
        return productRepository.findById(productId)
                .flatMap(product ->
                        resolveImages(product.getId())
                                .map(images -> {
                                    GuestProductResponseFull response = productMapper.toResponseFull(product);
                                    response.setImages(images);
                                    response.setVariants(null); // no necesario en orden
                                    return response;
                                })
                );
    }

    public Flux<GuestProductResponseFull> searchProductsFull(String query, Long categoryId) {
        return searchProductsFull(query, categoryId, List.of());
    }

    public Flux<GuestProductResponseFull> searchProductsFull(String query, Long categoryId, List<Long> facetIds) {
        return searchProductsFull(query, categoryId, facetIds, null, null, null, null);
    }

    public Flux<GuestProductResponseFull> searchProductsFull(
            String query, Long categoryId, List<Long> facetIds,
            List<Long> brandIds, java.math.BigDecimal minPrice, java.math.BigDecimal maxPrice, Integer minRating) {
        if (query == null || query.trim().isEmpty()) {
            return Flux.empty();
        }
        String normalizedQuery = query.trim();

        Flux<Product> byNameFlux = (categoryId != null)
                ? productRepository.findVisibleForGuestByNameContainingAndCategory(normalizedQuery, categoryId)
                : productRepository.findVisibleForGuestByNameContaining(normalizedQuery);

        Flux<Product> byFacetFlux = facetService.findProductIdsByFacetQuery(normalizedQuery, categoryId)
                .flatMapMany(ids -> ids.isEmpty() ? Flux.empty() : productRepository.findAllByIdIn(ids));

        boolean hasBrands = brandIds != null && !brandIds.isEmpty();
        Flux<Product> productsFlux = Flux.concat(byNameFlux, byFacetFlux)
                .distinct(Product::getId)
                .filter(p -> !hasBrands || (p.getBrandId() != null && brandIds.contains(p.getBrandId())));

        Flux<GuestProductResponseFull> results = productsFlux
                .flatMap(product ->
                        Mono.zip(
                                resolveImages(product.getId()),
                                resolveVariants(product.getId())
                        ).map(tuple -> {
                            GuestProductResponseFull response = productMapper.toResponseFull(product);
                            response.setImages(tuple.getT1());
                            response.setVariants(tuple.getT2());
                            return response;
                        })
                )
                .filter(product -> matchesPriceRange(product, minPrice, maxPrice));

        boolean hasFacets = facetIds != null && !facetIds.isEmpty();
        boolean hasRating = minRating != null && minRating >= 1;
        if (!hasFacets && !hasRating) return results;

        Mono<List<Long>> facetIdsMono = hasFacets ? facetService.findProductsMatching(facetIds) : Mono.just(List.of());
        Mono<List<Long>> ratingIdsMono = hasRating ? reviewService.findProductIdsByMinRating(minRating) : Mono.just(List.of());
        return Mono.zip(facetIdsMono, ratingIdsMono).flatMapMany(tuple ->
                results.filter(p -> (!hasFacets || tuple.getT1().contains(p.getId()))
                        && (!hasRating || tuple.getT2().contains(p.getId()))));
    }

    // ── Helpers privados, reutilizados por los 3 métodos públicos ─────

    private Mono<List<GuestProductImageResponse>> resolveImages(Long productId) {
        return productImageRepository.findByProductId(productId)
                .map(productImageMapper::toResponse)
                .collectList();
    }

    private Mono<List<GuestVariantResponseFull>> resolveVariants(Long productId) {
        return discountCampaignService.getBestActiveAutoWebDiscount()
                .map(DiscountCampaignService.ActiveAutoDiscount::percent)
                .defaultIfEmpty(java.math.BigDecimal.ZERO)
                .flatMap(autoPercent -> variantRepository.findByProductId(productId)
                        .flatMap(variant ->
                                variantImageRepository.findByProductVariantId(variant.getId())
                                        .map(variantImageMapper::toResponse)
                                        .collectList()
                                        .map(images -> {
                                            GuestVariantResponseFull variantResponse = variantMapper.toResponseFull(variant);
                                            variantResponse.setImages(images);
                                            applyActiveDiscount(variant, variantResponse, autoPercent);
                                            return variantResponse;
                                        })
                        )
                        .collectList());
    }

    private void applyActiveDiscount(
            com.example.entity.ProductVariant variant,
            GuestVariantResponseFull response,
            java.math.BigDecimal autoWebPercent) {
        var basePrice = variant.getPrice();
        response.setRegularPrice(basePrice);
        var variantPercent = variant.getDiscountPercent();
        var now = java.time.LocalDateTime.now();
        boolean variantActive = variantPercent != null && variantPercent.signum() > 0
                && (variant.getDiscountStartAt() == null || !now.isBefore(variant.getDiscountStartAt()))
                && (variant.getDiscountEndAt() == null || !now.isAfter(variant.getDiscountEndAt()));

        java.math.BigDecimal effectivePercent = variantActive ? variantPercent : java.math.BigDecimal.ZERO;
        if (autoWebPercent != null && autoWebPercent.compareTo(effectivePercent) > 0) {
            effectivePercent = autoWebPercent;
        }

        if (effectivePercent.signum() > 0 && basePrice != null) {
            response.setDiscountPercent(effectivePercent);
            response.setPrice(basePrice.multiply(java.math.BigDecimal.ONE
                    .subtract(effectivePercent.divide(new java.math.BigDecimal("100"), 6, java.math.RoundingMode.HALF_UP)))
                    .setScale(2, java.math.RoundingMode.HALF_UP));
        } else {
            response.setDiscountPercent(java.math.BigDecimal.ZERO);
        }
    }


    // ── Wholesaler ────────────────────────────────────────────────────

    public Mono<GuestProductResponseFull> getProductByIdFull(Long id, boolean wholesale) {
        if (!wholesale) return getProductByIdFull(id);
        return productRepository.findById(id).flatMap(this::toWholesaleResponse);
    }

    public Mono<PageResponse<GuestProductResponseFull>> getWholesaleProductsFull(Pageable pageable) {
        return productRepository.countWholesaleVisible().flatMap(total ->
                productRepository.findWholesaleVisible(pageable.getPageSize(), pageable.getOffset())
                        .flatMapSequential(this::toWholesaleResponse)
                        .collectList()
                        .map(list -> PageResponse.of(list, pageable.getPageNumber(), pageable.getPageSize(), total))
        );
    }

    private Mono<GuestProductResponseFull> toWholesaleResponse(Product product) {
        return Mono.zip(
                resolveImages(product.getId()),
                resolveVariants(product.getId()),
                resolveSaleTemplates(product.getId())
        ).map(t -> {
            List<GuestVariantResponseFull> variants = t.getT2();

            Map<Long, Integer> stockByVariant = variants.stream()
                    .collect(Collectors.toMap(
                            GuestVariantResponseFull::getId,
                            GuestVariantResponseFull::getStock,
                            (a, b) -> a));

            List<ManagerSaleTemplateResponse> available = t.getT3().stream()
                    .filter(tpl -> isAvailable(tpl, stockByVariant))
                    .toList();

            GuestProductResponseFull r = productMapper.toResponseFull(product);
            r.setImages(t.getT1());
            r.setVariants(variants);
            r.setSaleTemplates(available.isEmpty() ? null : available);
            return r;
        });
    }

    /** Disponible si cada tono de la plantilla tiene stock >= la cantidad que pide */
    private boolean isAvailable(ManagerSaleTemplateResponse tpl, Map<Long, Integer> stockByVariant) {
        if (tpl.getItems() == null || tpl.getItems().isEmpty()) return false;
        return tpl.getItems().stream().allMatch(item ->
                stockByVariant.getOrDefault(item.getVariantId(), 0) >= item.getQuantity());
    }

    private Mono<List<ManagerSaleTemplateResponse>> resolveSaleTemplates(Long productId) {
        return saleTemplateService.getByProductId(productId)   // ajusta al método real
                .filter(t -> Boolean.TRUE.equals(t.getActive()))
                .sort(Comparator.comparing(ManagerSaleTemplateResponse::getTotalUnits))
                .collectList()
                .onErrorReturn(List.of());
    }
}
