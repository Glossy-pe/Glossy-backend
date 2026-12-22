package com.example.controller.Manager;

import com.example.dto.manager.request.variant.ManagerVariantBulkRequest;
import com.example.dto.manager.request.variant.ManagerVariantRequest;
import com.example.dto.manager.request.variant.ManagerStockRemovalRequest;
import com.example.dto.manager.request.variant.ManagerStockFoundRequest;
import com.example.dto.manager.request.variant.ManagerVariantDiscountRequest;
import com.example.dto.manager.response.images.ManagerProductImageResponse;
import com.example.dto.manager.response.images.ManagerVariantImageResponse;
import com.example.dto.manager.response.variant.ManagerVariantResponse;
import com.example.dto.manager.response.variant.ManagerVariantQueryProjectionResponse;
import com.example.dto.manager.response.variant.ManagerStockHistoryResponse;
import com.example.service.manager.images.ManagerVariantImageService;
import com.example.service.manager.variant.ManagerStockHistoryService;
import com.example.service.manager.variant.ManagerVariantService;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.*;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

@RestController
@RequestMapping("/manager/variants")
@RequiredArgsConstructor
public class ManagerVariantController {
    @Autowired
    private ManagerVariantService managerVariantService;

    @Autowired
    private ManagerVariantImageService managerVariantImageService;

    @Autowired
    private ManagerStockHistoryService managerStockHistoryService;

    @GetMapping
    public Flux<ManagerVariantResponse> getAll() {
        return managerVariantService.getAllVariants();
    }

    @GetMapping("/{id}")
    public Mono<ManagerVariantResponse> getById(@PathVariable Long id) {
        return managerVariantService.getVariantById(id);
    }

    @GetMapping("/stock-history/{productId}")
    public Mono<ManagerStockHistoryResponse> getStockHistory(@PathVariable Long productId) {
        return managerStockHistoryService.getProductHistory(productId);
    }

    @PostMapping("/stock-history/{productId}/remove")
    public Mono<Void> removeStockUnits(@PathVariable Long productId, @RequestBody ManagerStockRemovalRequest request) {
        return managerVariantService.removeStockUnits(productId, request);
    }

    @PostMapping("/stock-history/{productId}/found")
    public Mono<Void> restoreFoundStockUnits(@PathVariable Long productId, @RequestBody ManagerStockFoundRequest request) {
        return managerVariantService.restoreFoundStockUnits(productId, request);
    }

    @DeleteMapping("/stock-history/{productId}/batches/{batchId}")
    public Mono<Void> deleteStockBatch(@PathVariable Long productId, @PathVariable Long batchId) {
        return managerStockHistoryService.deleteBatch(productId, batchId);
    }

    @PostMapping("/stock-history/{productId}/batches/bulk-delete")
    public Mono<ManagerStockHistoryService.BulkDeleteBatchesResult> bulkDeleteStockBatches(
            @PathVariable Long productId,
            @RequestBody BulkDeleteBatchesRequest request) {
        return managerStockHistoryService.deleteBatchesBulk(productId, request != null ? request.batchIds() : null);
    }

    @DeleteMapping("/stock-history/{productId}/units/{unitId}")
    public Mono<Void> deleteStockUnit(@PathVariable Long productId, @PathVariable Long unitId) {
        return managerStockHistoryService.deleteUnit(productId, unitId);
    }

    @PostMapping("/stock-history/{productId}/units/bulk-delete")
    public Mono<ManagerStockHistoryService.BulkDeleteUnitsResult> bulkDeleteStockUnits(
            @PathVariable Long productId,
            @RequestBody BulkDeleteUnitsRequest request) {
        return managerStockHistoryService.deleteUnitsBulk(
                productId,
                request != null ? request.unitIds() : null,
                request != null ? request.quantitiesByVariant() : null);
    }

    @PostMapping("/stock-history/{productId}/link-orders")
    public Mono<ManagerStockHistoryService.OrderLinkResult> linkOrdersToBoxes(@PathVariable Long productId) {
        return managerStockHistoryService.linkUnlinkedOrdersToBoxes(productId);
    }

    @PostMapping("/stock-history/{productId}/unlink-orders")
    public Mono<ManagerStockHistoryService.OrderLinkResult> unlinkOrdersFromBoxes(@PathVariable Long productId) {
        return managerStockHistoryService.unlinkOrdersFromBoxes(productId);
    }

    @PostMapping("/bulk")
    public Flux<ManagerVariantResponse> createBulk(@RequestBody ManagerVariantBulkRequest request) {
        return managerVariantService.createBulk(request);
    }

    @GetMapping("/{id}/images")
    public Flux<ManagerVariantImageResponse> getByVariantId(@PathVariable Long id) {
        return managerVariantImageService.getByVariantId(id);
    }

    @GetMapping("/query-projection/{variantId}")
    public Mono<ManagerVariantQueryProjectionResponse> getVariantQueryProjectionDetail(@PathVariable Long variantId) {
        return managerVariantService.getVariantDetail(variantId);
    }

    @PostMapping
    public Mono<ManagerVariantResponse> create(@RequestBody ManagerVariantRequest request) {
        return managerVariantService.create(request);
    }

    @PutMapping("/{id}")
    public Mono<ManagerVariantResponse> update(
            @PathVariable Long id,
            @RequestBody ManagerVariantRequest request
    ) {
        return managerVariantService.update(id, request);
    }

    @PutMapping("/{id}/discount")
    public Mono<ManagerVariantResponse> setDiscount(
            @PathVariable Long id,
            @RequestBody ManagerVariantDiscountRequest request) {
        return managerVariantService.setDiscount(id, request);
    }

    @DeleteMapping("/{id}")
    public Mono<Void> delete(@PathVariable Long id) {
        return managerVariantService.delete(id);
    }

    public record BulkDeleteBatchesRequest(java.util.List<Long> batchIds) {}

    public record BulkDeleteUnitsRequest(
            java.util.List<Long> unitIds,
            java.util.Map<Long, Integer> quantitiesByVariant
    ) {}
}
