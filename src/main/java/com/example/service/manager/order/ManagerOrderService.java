package com.example.service.manager.order;

import com.example.dto.manager.request.order.ManagerOrderRequest;
import com.example.dto.manager.response.order.ManagerOrderCalendarResponse;
import com.example.dto.manager.response.order.ManagerOrderResponse;
import com.example.dto.manager.response.order.ManagerOrderStockCheckResponse;
import com.example.dto.manager.response.order_item.ManagerOrderItemResponseStructured;
import com.example.entity.Order;
import com.example.entity.OrderStatus;
import com.example.exception.InsufficientStockException;
import com.example.exception.ResourceNotFoundException;
import com.example.mapper.manager.ManagerOrderMapper;
import com.example.repository.OrderItemRepository;
import com.example.repository.OrderRepository;
import com.example.repository.OrderStatusRepository;
import com.example.repository.VariantRepository;
import com.example.service.manager.variant.ManagerVariantService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

@Service
public class ManagerOrderService {

    @Autowired
    private OrderRepository orderRepository;

    @Autowired
    private OrderItemRepository orderItemRepository;

    @Autowired
    private OrderStatusRepository orderStatusRepository;

    @Autowired
    private VariantRepository variantRepository;

    @Autowired
    private ManagerVariantService managerVariantService;

    @Autowired
    private ManagerOrderMapper managerOrderMapper;

//    public Mono<PageResponse<ManagerOrderResponse>> getAllOrders(
//            String name,
//            Pageable pageable
//    ) {
//        return orderRepository.count(name)
//                .flatMap(total ->
//                        orderRepository.findAllBy(
//                                        name,
//                                        pageable.getPageSize(),
//                                        pageable.getOffset()
//                                )
//                                .map(managerOrderMapper::toResponse)
//                                .collectList()
//                                .map(orders -> PageResponse.of(
//                                        orders,
//                                        pageable.getPageNumber(),
//                                        pageable.getPageSize(),
//                                        total
//                                ))
//                );
//    }

    public Flux<ManagerOrderResponse> search(String q, Long excludeOrderId, int limit) {
        String normalized = (q == null || q.isBlank()) ? null : q.trim();
        int safeLimit = Math.min(Math.max(limit, 1), 30);
        return orderRepository.searchOrders(normalized, excludeOrderId, safeLimit)
                .map(managerOrderMapper::toResponse);
    }

    public Mono<ManagerOrderResponse> getOrderById(Long id) {
        return orderRepository.findById(id)
                .map(managerOrderMapper::toResponse);
    }

    public Mono<ManagerOrderResponse> create(ManagerOrderRequest request) {
        Order entity = managerOrderMapper.toEntity(request);
        entity.setOrderCode(generateOrderCode());
        entity.setPublicToken(UUID.randomUUID().toString());

        return orderRepository.save(entity)
                .map(managerOrderMapper::toResponse);
    }

    public Mono<ManagerOrderStockCheckResponse> checkStock(Long orderId) {
        return orderRepository.existsById(orderId)
                .flatMap(exists -> {
                    if (!exists) {
                        return Mono.error(new ResourceNotFoundException("Order not found with id: " + orderId));
                    }
                    return orderItemRepository.findStructuredByOrderId(orderId)
                            .collectList()
                            .flatMap(items -> {
                                if (items.isEmpty()) {
                                    return Mono.just(new ManagerOrderStockCheckResponse(true, List.of()));
                                }
                                Map<Long, List<ManagerOrderItemResponseStructured>> byVariant = new LinkedHashMap<>();
                                for (ManagerOrderItemResponseStructured item : items) {
                                    byVariant.computeIfAbsent(item.getProductVariantId(), k -> new java.util.ArrayList<>()).add(item);
                                }
                                return Flux.fromIterable(byVariant.entrySet())
                                        .concatMap(entry -> {
                                            Long variantId = entry.getKey();
                                            List<ManagerOrderItemResponseStructured> group = entry.getValue();
                                            int requested = group.stream().mapToInt(ManagerOrderItemResponseStructured::getQuantity).sum();
                                            ManagerOrderItemResponseStructured sample = group.get(0);

                                            return variantRepository.findById(variantId)
                                                    .map(v -> {
                                                        int available = v.getStock();
                                                        int missing = Math.max(requested - available, 0);
                                                        return new ManagerOrderStockCheckResponse.ItemStockStatus(
                                                                variantId,
                                                                sample.getProductName(),
                                                                sample.getToneName(),
                                                                requested,
                                                                available,
                                                                missing,
                                                                missing == 0
                                                        );
                                                    })
                                                    .switchIfEmpty(Mono.just(new ManagerOrderStockCheckResponse.ItemStockStatus(
                                                            variantId,
                                                            sample.getProductName(),
                                                            sample.getToneName(),
                                                            requested,
                                                            0,
                                                            requested,
                                                            false
                                                    )));
                                        })
                                        .collectList()
                                        .map(statuses -> {
                                            boolean allOk = statuses.stream().allMatch(ManagerOrderStockCheckResponse.ItemStockStatus::isAvailable);
                                            return new ManagerOrderStockCheckResponse(allOk, statuses);
                                        });
                            });
                });
    }

    @Transactional
    public Mono<ManagerOrderResponse> changeStatus(Long id, Long targetStatusId) {
        return orderRepository.findById(id)
                .switchIfEmpty(Mono.error(new ResourceNotFoundException("Order not found with id: " + id)))
                .flatMap(order ->
                        applyStatusTransition(order.getId(), order.getOrderStatusId(), targetStatusId)
                                .then(Mono.defer(() -> {
                                    order.setOrderStatusId(targetStatusId);
                                    return orderRepository.save(order);
                                }))
                )
                .map(managerOrderMapper::toResponse);
    }

    @Transactional
    public Mono<ManagerOrderResponse> update(Long id, ManagerOrderRequest request) {
        return orderRepository.findById(id)
                .switchIfEmpty(Mono.error(new ResourceNotFoundException("Order not found with id: " + id)))
                .flatMap(order -> {
                    Long oldStatusId = order.getOrderStatusId();
                    Long newStatusId = request.getOrderStatusId() != null ? request.getOrderStatusId() : oldStatusId;

                    return applyStatusTransition(order.getId(), oldStatusId, newStatusId)
                            .then(Mono.defer(() -> {
                                managerOrderMapper.updateEntity(request, order);
                                return orderRepository.save(order);
                            }));
                })
                .map(managerOrderMapper::toResponse);
    }

    @Transactional
    public Mono<Void> delete(Long id) {
        return orderRepository.findById(id)
                .switchIfEmpty(Mono.error(new ResourceNotFoundException("Order not found with id: " + id)))
                .flatMap(order ->
                        reservesStock(order.getOrderStatusId())
                                .flatMap(shouldRestore -> {
                                    Mono<Void> stockStep = shouldRestore
                                            ? orderItemRepository.findByOrderId(id)
                                                    .concatMap(item -> managerVariantService.restoreStockForOrder(item.getId(), item.getProductVariantId(), item.getQuantity()))
                                                    .then()
                                            : Mono.empty();
                                    return stockStep
                                            .then(orderItemRepository.deleteAllByOrderId(id))
                                            .then(orderRepository.deleteById(id));
                                })
                );
    }

    private Mono<Void> applyStatusTransition(Long orderId, Long oldStatusId, Long newStatusId) {
        if (Objects.equals(oldStatusId, newStatusId)) {
            return Mono.empty();
        }
        return Mono.zip(reservesStock(oldStatusId), reservesStock(newStatusId))
                .flatMap(tuple -> {
                    boolean oldReserves = tuple.getT1();
                    boolean newReserves = tuple.getT2();

                    if (oldReserves && !newReserves) {
                        // Activa → Cotización: devolver stock de todos los items
                        return orderItemRepository.findByOrderId(orderId)
                                .concatMap(item -> managerVariantService.restoreStockForOrder(item.getId(), item.getProductVariantId(), item.getQuantity()))
                                .then();
                    }

                    if (!oldReserves && newReserves) {
                        // Cotización → Activa: verificar disponibilidad y descontar stock
                        return checkStock(orderId)
                                .flatMap(check -> {
                                    if (!check.isAllAvailable()) {
                                        List<ManagerOrderStockCheckResponse.ItemStockStatus> shortages = check.getItems().stream()
                                                .filter(i -> !i.isAvailable())
                                                .toList();
                                        return Mono.error(new InsufficientStockException(
                                                "Stock insuficiente para activar la orden.", shortages));
                                    }
                                    return orderItemRepository.findByOrderId(orderId)
                                            .concatMap(item -> managerVariantService.deductStockForOrder(
                                                    item.getProductVariantId(), item.getQuantity(), item.getId()))
                                            .then();
                                });
                    }

                    return Mono.empty();
                });
    }

    private Mono<Boolean> reservesStock(Long orderStatusId) {
        if (orderStatusId == null) return Mono.just(true);
        return orderStatusRepository.findById(orderStatusId)
                .map(status -> !Boolean.FALSE.equals(status.getReservesStock()))
                .defaultIfEmpty(true);
    }


    public Flux<ManagerOrderCalendarResponse> getScheduledBetween(LocalDateTime from, LocalDateTime to) {
        return orderRepository.findScheduledBetween(from, to)
                .flatMap(this::toCalendarResponse);
    }

    public Mono<ManagerOrderCalendarResponse> updateScheduledSendAt(Long id, LocalDateTime scheduledSendAt) {
        return orderRepository.updateScheduledSendAt(id, scheduledSendAt)
                .flatMap(rows -> rows == 0
                        ? Mono.error(new ResourceNotFoundException("Order not found with id: " + id))
                        : orderRepository.findById(id))
                .flatMap(this::toCalendarResponse);
    }

    private Mono<ManagerOrderCalendarResponse> toCalendarResponse(Order order) {
        ManagerOrderCalendarResponse response = managerOrderMapper.toCalendarResponse(order);
        Mono<List<com.example.entity.OrderItem>> items = orderItemRepository.findByOrderId(order.getId()).collectList();
        Mono<Boolean> separated = order.getOrderStatusId() == null
                ? Mono.just(true)
                : orderStatusRepository.findById(order.getOrderStatusId())
                    .map(status -> !Boolean.FALSE.equals(status.getReservesStock()))
                    .defaultIfEmpty(true);
        return Mono.zip(items, separated).map(tuple -> {
            int total = tuple.getT1().stream().mapToInt(item -> Math.max(0, item.getQuantity())).sum();
            int packed = tuple.getT1().stream()
                    .filter(item -> Boolean.TRUE.equals(item.getIsPacked()))
                    .mapToInt(item -> Math.max(0, item.getQuantity())).sum();
            response.setTotalUnits(total);
            response.setPackedUnits(packed);
            response.setPackageComplete(total > 0 && packed >= total);
            response.setStockSeparated(tuple.getT2());
            return response;
        });
    }

    private String generateOrderCode() {
        String hex = UUID.randomUUID().toString().replace("-", "").substring(0, 8).toUpperCase();
        return "ORD-" + hex;
    }
}
