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
import com.example.service.manager.sale.ManagerSaleTemplateService;
import com.example.service.manager.product.ManagerProductFacetService;
import com.example.service.review.ProductReviewService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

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

    public Mono<GuestProductResponseFull> getProductByIdFull(Long id) {
        return productRepository.findById(id)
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
                );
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
                        } else {
                            all.sort(byId.reversed());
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
        if (categoryId != null) {
            return switch (sort != null ? sort : "") {
                case "newest"     -> productRepository.findAllVisibleForGuestByCategoryOrderByNewest(categoryId, limit, offset);
                case "oldest"     -> productRepository.findAllVisibleForGuestByCategoryOrderByOldest(categoryId, limit, offset);
                case "price_asc"  -> productRepository.findAllVisibleForGuestByCategoryOrderByPriceAsc(categoryId, limit, offset);
                case "price_desc" -> productRepository.findAllVisibleForGuestByCategoryOrderByPriceDesc(categoryId, limit, offset);
                default           -> productRepository.findAllVisibleForGuestByCategory(categoryId, limit, offset);
            };
        } else {
            return switch (sort != null ? sort : "") {
                case "newest"     -> productRepository.findAllVisibleForGuestOrderByNewest(limit, offset);
                case "oldest"     -> productRepository.findAllVisibleForGuestOrderByOldest(limit, offset);
                case "price_asc"  -> productRepository.findAllVisibleForGuestOrderByPriceAsc(limit, offset);
                case "price_desc" -> productRepository.findAllVisibleForGuestOrderByPriceDesc(limit, offset);
                default           -> productRepository.findAllVisibleForGuest(limit, offset);
            };
        }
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
        return variantRepository.findByProductId(productId)
                .flatMap(variant ->
                        variantImageRepository.findByProductVariantId(variant.getId())
                                .map(variantImageMapper::toResponse)
                                .collectList()
                                .map(images -> {
                                    GuestVariantResponseFull variantResponse = variantMapper.toResponseFull(variant);
                                    variantResponse.setImages(images);
                                    applyActiveDiscount(variant, variantResponse);
                                    return variantResponse;
                                })
                )
                .collectList();
    }

    private void applyActiveDiscount(com.example.entity.ProductVariant variant, GuestVariantResponseFull response) {
        var basePrice = variant.getPrice();
        response.setRegularPrice(basePrice);
        var percent = variant.getDiscountPercent();
        var now = java.time.LocalDateTime.now();
        boolean active = percent != null && percent.signum() > 0
                && (variant.getDiscountStartAt() == null || !now.isBefore(variant.getDiscountStartAt()))
                && (variant.getDiscountEndAt() == null || !now.isAfter(variant.getDiscountEndAt()));
        if (active && basePrice != null) {
            response.setDiscountPercent(percent);
            response.setPrice(basePrice.multiply(java.math.BigDecimal.ONE
                    .subtract(percent.divide(new java.math.BigDecimal("100"), 6, java.math.RoundingMode.HALF_UP)))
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
