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
        if (query == null || query.trim().isEmpty()) {
            return Flux.empty();
        }
        String normalizedQuery = query.trim();

        Flux<Product> productsFlux = (categoryId != null)
                ? productRepository.findVisibleForGuestByNameContainingAndCategory(normalizedQuery, categoryId)
                : productRepository.findVisibleForGuestByNameContaining(normalizedQuery);

        return productsFlux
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
                                    return variantResponse;
                                })
                )
                .collectList();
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