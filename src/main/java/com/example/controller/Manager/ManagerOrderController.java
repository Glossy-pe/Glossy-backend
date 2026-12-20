package com.example.controller.Manager;

import com.example.dto.admin.response.page.PageResponse;
import com.example.dto.manager.request.order.ManagerOrderRequest;
import com.example.dto.manager.request.order.ManagerOrderScheduleRequest;
import com.example.dto.manager.request.order.ManagerOrderStatusChangeRequest;
import com.example.dto.manager.request.order_item.ManagerOrderItemBatchRequest;
import com.example.dto.manager.response.order.ManagerOrderCalendarResponse;
import com.example.dto.manager.response.order.ManagerOrderHistoryEventResponse;
import com.example.dto.manager.response.order.ManagerOrderResponse;
import com.example.dto.manager.response.order.ManagerOrderResponseFull;
import com.example.dto.manager.response.order.ManagerOrderSummaryResponse;
import com.example.dto.manager.response.order.ManagerOrderStockCheckResponse;
import com.example.dto.manager.response.order_item.ManagerOrderItemResponse;
import com.example.dto.manager.response.order_item.ManagerOrderItemResponseStructured;
import jakarta.validation.Valid;
import java.util.List;
import com.example.dto.manager.response.page.ManagerPageResponse;
import com.example.service.manager.order.ManagerOrderRestFullService;
import com.example.service.manager.order.ManagerOrderService;
import com.example.service.manager.order.ManagerOrderHistoryService;
import com.example.service.manager.order_item.ManagerOrderItemService;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.PageRequest;
import org.springframework.web.bind.annotation.*;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.time.LocalDateTime;

@RestController
@RequestMapping("/manager/orders")
@RequiredArgsConstructor
public class ManagerOrderController {

    @Autowired
    private ManagerOrderService managerOrderService;

    @Autowired
    private ManagerOrderHistoryService orderHistoryService;

    @Autowired
    private ManagerOrderRestFullService managerOrderRestFullService;

    @Autowired
    private ManagerOrderItemService orderItemService;

//    @GetMapping
//    public Mono<PageResponse<ManagerOrderResponse>> getAll(
//            @RequestParam(required = false) String name,
//            @RequestParam(defaultValue = "0") int page,
//            @RequestParam(defaultValue = "10") int size) {
//
//        return managerOrderService.getAllOrders(
//                name,
//                PageRequest.of(page, size)
//        );
//    }

    @GetMapping("/full")
    public Mono<PageResponse<ManagerOrderResponseFull>> getAllFull(
            @RequestParam(required = false) String name,
            @RequestParam(required = false) Long variantId,
            @RequestParam(required = false) Long orderStatusId,
            @RequestParam(required = false) Boolean isPaid,
            @RequestParam(required = false) Boolean isPacked,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "10") int size) {

        return managerOrderRestFullService.getAllOrdersFull(
                name,
                variantId,
                orderStatusId,
                isPaid,
                isPacked,
                PageRequest.of(page, size)
        );
    }

    @GetMapping("/summary")
    public Mono<PageResponse<ManagerOrderSummaryResponse>> getAllSummary(
            @RequestParam(required = false) String name,
            @RequestParam(required = false) Long variantId,
            @RequestParam(required = false) Long orderStatusId,
            @RequestParam(required = false) Boolean isPaid,
            @RequestParam(required = false) Boolean isPacked,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "10") int size) {

        return managerOrderRestFullService.getAllOrderSummaries(
                name,
                variantId,
                orderStatusId,
                isPaid,
                isPacked,
                PageRequest.of(page, size)
        );
    }

    @GetMapping("/search")
    public Flux<ManagerOrderResponse> search(
            @RequestParam(required = false) String q,
            @RequestParam(required = false) Long excludeOrderId,
            @RequestParam(required = false) Long customerId,
            @RequestParam(required = false) String customerName,
            @RequestParam(defaultValue = "15") int limit) {
        return managerOrderService.search(q, excludeOrderId, customerId, customerName, limit);
    }

    @GetMapping("/{id}")
    public Mono<ManagerOrderResponse> getById(@PathVariable Long id) {
        return managerOrderService.getOrderById(id);
    }

    @GetMapping("/{id}/full")
    public Mono<ManagerOrderResponseFull> getFullById(@PathVariable Long id) {
        return managerOrderRestFullService.getOrderByIdFull(id);
    }

    @GetMapping("/{id}/history")
    public Flux<ManagerOrderHistoryEventResponse> getHistory(@PathVariable Long id) {
        return orderHistoryService.getHistory(id);
    }

    @GetMapping("/{id}/stock-check")
    public Mono<ManagerOrderStockCheckResponse> checkStock(@PathVariable Long id) {
        return managerOrderService.checkStock(id);
    }

    @PatchMapping("/{id}/status")
    public Mono<ManagerOrderResponse> changeStatus(
            @PathVariable Long id,
            @Valid @RequestBody ManagerOrderStatusChangeRequest request) {
        return managerOrderService.changeStatus(id, request.getOrderStatusId());
    }


    @GetMapping("/calendar")
    public Flux<ManagerOrderCalendarResponse> getCalendar(
            @RequestParam LocalDateTime from,
            @RequestParam LocalDateTime to) {
        return managerOrderService.getScheduledBetween(from, to);
    }

    @PatchMapping("/{id}/scheduled-send-at")
    public Mono<ManagerOrderCalendarResponse> updateScheduledSendAt(
            @PathVariable Long id,
            @RequestBody ManagerOrderScheduleRequest request) {
        return managerOrderService.updateScheduledSendAt(id, request.getScheduledSendAt());
    }

    @GetMapping("/{id}/order-items")
    public Mono<ManagerPageResponse<ManagerOrderItemResponse>> getVariantsByProductId(
            @PathVariable Long id,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "10") int size) {
        return orderItemService.getVariantByOrderId(id, PageRequest.of(page, size));
    }

    @PostMapping("/{id}/order-items/batch")
    public Mono<List<ManagerOrderItemResponseStructured>> saveOrderItemsBatch(
            @PathVariable Long id,
            @Valid @RequestBody ManagerOrderItemBatchRequest request) {
        return orderItemService.saveBatch(id, request);
    }

    @PostMapping
    public Mono<ManagerOrderResponse> create(@RequestBody ManagerOrderRequest request) {
        return managerOrderService.create(request);
    }

    @PutMapping("/{id}")
    public Mono<ManagerOrderResponse> update(
            @PathVariable Long id,
            @RequestBody ManagerOrderRequest request
    ) {
        return managerOrderService.update(id, request);
    }

    @DeleteMapping("/{id}")
    public Mono<Void> delete(@PathVariable Long id) {
        return managerOrderService.delete(id);
    }

}
