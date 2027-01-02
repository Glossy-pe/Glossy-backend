package com.example.controller.Manager;

import com.example.dto.manager.response.images.ManagerProductImageResponse;
import com.example.dto.manager.response.variant.ManagerVariantResponse;
import com.example.service.manager.images.ManagerProductImageService;
import lombok.RequiredArgsConstructor;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.PageRequest;
import org.springframework.web.bind.annotation.*;

import com.example.dto.admin.response.page.PageResponse;
import com.example.dto.manager.request.product.ManagerProductRequest;
import com.example.dto.manager.request.product.ManagerInitialProductSetupRequest;
import com.example.dto.manager.response.product.ManagerProductPickerResponse;
import com.example.dto.manager.response.product.ManagerProductResponse;
import com.example.dto.manager.response.product.ManagerProductResponseFull;
import com.example.dto.manager.response.product.ManagerProductSummaryResponse;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import com.example.service.manager.product.ManagerProductRestFullService;
import com.example.service.manager.product.ManagerProductService;
import com.example.service.manager.product.ManagerInitialProductSetupService;
import com.example.service.manager.variant.ManagerVariantService;

@RestController
@RequestMapping("/manager/products")
@RequiredArgsConstructor
public class ManagerProductController {
    
    @Autowired
    private ManagerProductService managerProductService;

    @Autowired
    private ManagerProductRestFullService managerProductRestFullService;

    @Autowired
    private ManagerVariantService managerVariantService;

    @Autowired
    private ManagerInitialProductSetupService initialProductSetupService;

    @Autowired
    private ManagerProductImageService managerProductImageService;

    @GetMapping
    public Mono<PageResponse<ManagerProductResponseFull>> getAll(
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "10") int size,
            @RequestParam(required = false) Long categoryId,
            @RequestParam(required = false) String sort) {
        return managerProductRestFullService.getAllProductsFull(
                PageRequest.of(page, size), categoryId, sort);
    }

    @GetMapping("/summary")
    public Mono<PageResponse<ManagerProductSummaryResponse>> getSummaries(
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "12") int size,
            @RequestParam(required = false) Long categoryId,
            @RequestParam(required = false) String q,
            @RequestParam(required = false) String sort,
            @RequestParam(required = false) Boolean missingBoxConfig,
            @RequestParam(required = false) String templateFilter,
            @RequestParam(required = false) List<Long> brandIds,
            @RequestParam(required = false) BigDecimal minPrice,
            @RequestParam(required = false) BigDecimal maxPrice,
            @RequestParam(required = false) List<Long> facetIds,
            @RequestParam(required = false) Boolean active) {
        return managerProductRestFullService.getProductSummaries(
                page, size, categoryId, q, sort, missingBoxConfig, templateFilter,
                brandIds, minPrice, maxPrice, facetIds, active);
    }

    @GetMapping("/{id}")
    public Mono<ManagerProductResponse> getById(@PathVariable Long id) {
        return managerProductService.getProductById(id);
    }

    @GetMapping("/{id}/variants")
    public Flux<ManagerVariantResponse> getVariantsByProductId(@PathVariable Long id) {
        return managerVariantService.getVariantByProductId(id);
    }

    @PostMapping("/{id}/initial-stock-setup")
    public Mono<ManagerInitialProductSetupService.SetupResult> setupInitialStock(
            @PathVariable Long id,
            @RequestBody ManagerInitialProductSetupRequest request) {
        return initialProductSetupService.setup(id, request);
    }

    @GetMapping("/{id}/images")
    public Flux<ManagerProductImageResponse> getByProductId(@PathVariable Long id) {
        return managerProductImageService.getByProductId(id);
    }

    @PostMapping
    public Mono<ManagerProductResponse> create(@RequestBody ManagerProductRequest request) {
        return managerProductService.create(request);
    }

    @PutMapping("/{id}")
    public Mono<ManagerProductResponse> update(
            @PathVariable Long id,
            @RequestBody ManagerProductRequest request
    ) {
        return managerProductService.update(id, request);
    }

    @DeleteMapping("/{id}")
    public Mono<Void> delete(@PathVariable Long id) {
        return managerProductService.delete(id);
    }

    @GetMapping("/search")
    public Flux<ManagerProductResponseFull> search(
            @RequestParam(required = false) String q,
            @RequestParam(required = false) Long categoryId,
            @RequestParam(required = false) Long brandId) {
        return managerProductRestFullService.searchProductsFull(q, categoryId, brandId);
    }

    @GetMapping("/recent-ordered")
    public Flux<ManagerProductResponseFull> getRecentOrdered(
            @RequestParam(required = false) Long brandId,
            @RequestParam(defaultValue = "8") int limit) {
        return managerProductRestFullService.getRecentOrderedProductsFull(brandId, limit);
    }

    @GetMapping("/picker")
    public Mono<List<ManagerProductPickerResponse>> searchForPicker(
            @RequestParam(required = false) String q,
            @RequestParam(required = false) Long brandId,
            @RequestParam(required = false) Long categoryId,
            @RequestParam(defaultValue = "8") int limit) {
        return managerProductRestFullService.searchProductsForPicker(q, brandId, categoryId, limit);
    }

    @GetMapping("/variants/batch")
    public Mono<Map<Long, List<ManagerProductPickerResponse.VariantOption>>> getVariantsBatch(
            @RequestParam List<Long> productIds) {
        return managerProductRestFullService.getVariantsByProductIdsBatch(productIds);
    }
}
