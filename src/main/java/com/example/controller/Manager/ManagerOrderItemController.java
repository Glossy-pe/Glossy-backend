package com.example.controller.Manager;

import com.example.dto.admin.request.order_item.OrderItemRequest;
import com.example.dto.admin.response.order_item.OrderItemResponse;
import com.example.dto.manager.request.order_item.ManagerMoveOrderItemsRequest;
import com.example.dto.manager.request.order_item.ManagerOrderItemRequest;
import jakarta.validation.Valid;
import com.example.dto.manager.response.order_item.ManagerOrderItemResponse;
import com.example.dto.manager.response.order_item.ManagerOrderItemResponseFull;
import com.example.dto.manager.response.page.ManagerPageResponse;
import com.example.dto.manager.response.product.ManagerProductOrderResponse;
import com.example.service.manager.order_item.ManagerOrderItemService;
import com.example.service.order_item.OrderItemService;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.PageRequest;
import org.springframework.web.bind.annotation.*;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

@RestController
@RequestMapping("/manager/order-items")
@RequiredArgsConstructor
public class ManagerOrderItemController {
    @Autowired
    private ManagerOrderItemService managerOrderItemService;

    @GetMapping
    public Flux<ManagerOrderItemResponse> getAll() {
        return managerOrderItemService.getAll();
    }

    @GetMapping("/full")
    public Mono<ManagerPageResponse<ManagerOrderItemResponseFull>> getAllFull(
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "10") int size) {
        return managerOrderItemService.getAllFull(PageRequest.of(page, size));
    }

    @GetMapping("/{id}")
    public Mono<ManagerOrderItemResponse> getById(@PathVariable Long id) {
        return managerOrderItemService.getOrderItemById(id);
    }

    @PostMapping
    public Mono<ManagerOrderItemResponse> create(@RequestBody ManagerOrderItemRequest request) {
        return managerOrderItemService.create(request);
    }

    @PutMapping("/{id}")
    public Mono<ManagerOrderItemResponse> update(
            @PathVariable Long id,
            @RequestBody ManagerOrderItemRequest request
    ) {
        return managerOrderItemService.update(id, request);
    }

    @PatchMapping("/move")
    public Flux<ManagerOrderItemResponse> moveItems(@Valid @RequestBody ManagerMoveOrderItemsRequest request) {
        return managerOrderItemService.moveItems(request.getOrderItemIds(), request.getTargetOrderId());
    }

    @DeleteMapping("/{id}")
    public Mono<Void> delete(@PathVariable Long id) {
        return managerOrderItemService.delete(id);
    }

    @GetMapping("/by-product/{productId}")
    public Mono<ManagerPageResponse<ManagerProductOrderResponse>> getOrdersByProduct(
            @PathVariable Long productId,
            @RequestParam(required = false) String name,
            @RequestParam(required = false) Long orderStatusId,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "10") int size) {
        return managerOrderItemService.getOrdersByProduct(
                productId, name, orderStatusId, PageRequest.of(page, size));
    }
}
