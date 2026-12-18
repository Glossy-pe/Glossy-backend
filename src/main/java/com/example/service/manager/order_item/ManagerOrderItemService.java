package com.example.service.manager.order_item;

import com.example.dto.manager.request.order_item.ManagerOrderItemBatchRequest;
import com.example.dto.manager.request.order_item.ManagerOrderItemRequest;
import com.example.dto.manager.response.order_item.ManagerOrderItemResponse;
import com.example.dto.manager.response.order_item.ManagerOrderItemResponseFull;
import com.example.dto.manager.response.order_item.ManagerOrderItemResponseStructured;
import com.example.dto.manager.response.page.ManagerPageResponse;
import com.example.dto.manager.response.product.ManagerProductOrderResponse;
import com.example.dto.manager.response.product.ManagerProductOrderRow;
import com.example.dto.manager.response.product.ManagerProductOrderVariantResponse;
import com.example.entity.OrderItem;
import com.example.exception.ResourceNotFoundException;
import com.example.mapper.manager.ManagerOrderItemMapper;
import com.example.repository.OrderItemRepository;
import com.example.repository.OrderRepository;
import com.example.repository.OrderStatusRepository;
import com.example.repository.VariantRepository;
import com.example.service.manager.variant.ManagerVariantService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import com.example.exception.DuplicateOrderItemException;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;

@Service
public class ManagerOrderItemService {

    @Autowired
    private OrderItemRepository orderItemRepository;

    @Autowired
    private OrderRepository orderRepository;

    @Autowired
    private OrderStatusRepository orderStatusRepository;

    @Autowired
    private VariantRepository variantRepository;

    @Autowired
    private ManagerOrderItemMapper managerOrderItemMapper;

    @Autowired
    private ManagerVariantService managerVariantService;

    public Flux<ManagerOrderItemResponse> getAll() {
        return orderItemRepository.findAll().map(managerOrderItemMapper::toResponse);
    }

    public Mono<ManagerPageResponse<ManagerOrderItemResponseFull>> getAllFull(PageRequest pageable) {
        Mono<Long> totalElements = orderItemRepository.count();

        Flux<ManagerOrderItemResponseFull> content = orderItemRepository.findAllBy(pageable)
                .flatMap(item -> {
                    ManagerOrderItemResponseFull response = managerOrderItemMapper.toResponseFull(item);
                    return variantRepository.findVariantDetailById(item.getProductVariantId())
                            .doOnNext(response::setVariant)
                            .thenReturn(response);
                });

        return Mono.zip(content.collectList(), totalElements)
                .map(tuple -> ManagerPageResponse.of(tuple.getT1(), pageable.getPageNumber(), pageable.getPageSize(), tuple.getT2()));
    }

    public Mono<ManagerOrderItemResponse> getOrderItemById(Long id) {
        return orderItemRepository.findById(id)
                .map(managerOrderItemMapper::toResponse);
    }

    public Mono<ManagerPageResponse<ManagerOrderItemResponse>> getVariantByOrderId(Long id, PageRequest pageable) {
        Mono<Long> totalElements = orderItemRepository.countByOrderId(id);
        Flux<ManagerOrderItemResponse> content = orderItemRepository.findByOrderId(id, pageable)
                .map(managerOrderItemMapper::toResponse);

        return Mono.zip(content.collectList(), totalElements)
                .map(tuple -> ManagerPageResponse.of(tuple.getT1(), pageable.getPageNumber(), pageable.getPageSize(), tuple.getT2()));
    }

    private Mono<Boolean> orderReservesStock(Long orderId) {
        if (orderId == null) return Mono.just(true);
        return orderRepository.findById(orderId)
                .flatMap(order -> {
                    if (order.getOrderStatusId() == null) return Mono.just(true);
                    return orderStatusRepository.findById(order.getOrderStatusId())
                            .map(status -> !Boolean.FALSE.equals(status.getReservesStock()))
                            .defaultIfEmpty(true);
                })
                .defaultIfEmpty(true);
    }

    @Transactional
    public Mono<ManagerOrderItemResponse> create(ManagerOrderItemRequest request) {
        return orderReservesStock(request.getOrderId())
                .flatMap(reserves -> {
                    return orderItemRepository.save(managerOrderItemMapper.toEntity(request))
                            .flatMap(saved -> (reserves
                                    ? managerVariantService.deductStockForOrder(saved.getProductVariantId(), saved.getQuantity(), saved.getId())
                                    : Mono.<Void>empty()).thenReturn(saved));
                })
                .map(managerOrderItemMapper::toResponse);
    }

    @Transactional
    public Mono<ManagerOrderItemResponse> update(Long id, ManagerOrderItemRequest request) {
        return orderItemRepository.findById(id)
                .switchIfEmpty(Mono.error(new ResourceNotFoundException("OrderItem not found with id: " + id)))
                .flatMap(item -> orderReservesStock(item.getOrderId())
                        .flatMap(reserves -> {
                            Mono<Void> stockAdjustment = Mono.empty();
                            if (reserves) {
                                if (!Objects.equals(item.getProductVariantId(), request.getProductVariantId())) {
                                    stockAdjustment = managerVariantService.restoreStockForOrder(item.getId(), item.getProductVariantId(), item.getQuantity())
                                            .then(managerVariantService.deductStockForOrder(request.getProductVariantId(), request.getQuantity(), item.getId()));
                                } else {
                                    int diff = request.getQuantity() - item.getQuantity();
                                    if (diff > 0) {
                                        stockAdjustment = managerVariantService.deductStockForOrder(item.getProductVariantId(), diff, item.getId());
                                    } else if (diff < 0) {
                                        stockAdjustment = managerVariantService.restoreStockForOrder(item.getId(), item.getProductVariantId(), Math.abs(diff));
                                    }
                                }
                            }
                            return stockAdjustment.then(Mono.defer(() -> {
                                managerOrderItemMapper.updateEntity(request, item);
                                return orderItemRepository.save(item);
                            }));
                        }))
                .map(managerOrderItemMapper::toResponse);
    }

    @Transactional
    public Flux<ManagerOrderItemResponse> moveItems(List<Long> orderItemIds, Long targetOrderId) {
        return orderRepository.findById(targetOrderId)
                .switchIfEmpty(Mono.error(new ResourceNotFoundException("Target order not found with id: " + targetOrderId)))
                .flatMap(targetOrder -> orderReservesStock(targetOrderId))
                .flatMapMany(targetReserves ->
                        Flux.fromIterable(orderItemIds)
                                .distinct()
                                .concatMap(itemId ->
                                        orderItemRepository.findById(itemId)
                                                .switchIfEmpty(Mono.error(new ResourceNotFoundException("OrderItem not found with id: " + itemId)))
                                                .flatMap(item ->
                                                        orderReservesStock(item.getOrderId())
                                                                .flatMap(sourceReserves -> {
                                                                    Mono<Void> stockStep = Mono.empty();
                                                                    if (sourceReserves && !targetReserves) {
                                                                        stockStep = managerVariantService.restoreStockForOrder(item.getId(), item.getProductVariantId(), item.getQuantity());
                                                                    } else if (!sourceReserves && targetReserves) {
                                                                        stockStep = managerVariantService.deductStockForOrder(item.getProductVariantId(), item.getQuantity(), item.getId());
                                                                    }
                                                                    return stockStep.then(Mono.defer(() -> {
                                                                        item.setOrderId(targetOrderId);
                                                                        return orderItemRepository.save(item);
                                                                    }));
                                                                })
                                                )
                                                .map(managerOrderItemMapper::toResponse)
                                )
                );
    }

    @Transactional
    public Mono<List<ManagerOrderItemResponseStructured>> saveBatch(
            Long orderId,
            ManagerOrderItemBatchRequest request
    ) {
        List<Long> deleteIds = request.getDeleteIds() != null ? request.getDeleteIds() : List.of();
        List<ManagerOrderItemBatchRequest.UpdateItem> updates = request.getUpdate() != null ? request.getUpdate() : List.of();
        List<ManagerOrderItemRequest> creates = request.getCreate() != null ? request.getCreate() : List.of();

        return orderRepository.findById(orderId)
                .switchIfEmpty(Mono.error(new ResourceNotFoundException("Order not found with id: " + orderId)))
                .flatMap(order -> orderReservesStock(orderId))
                .flatMap(reserves -> {
                    Mono<Void> deletesMono = Flux.fromIterable(deleteIds)
                            .distinct()
                            .concatMap(id -> orderItemRepository.findById(id)
                                    .switchIfEmpty(Mono.error(new ResourceNotFoundException("OrderItem not found with id: " + id)))
                                    .flatMap(item -> {
                                        if (!orderId.equals(item.getOrderId())) {
                                            return Mono.error(new IllegalArgumentException("OrderItem " + id + " does not belong to order " + orderId));
                                        }
                                        Mono<Void> stockStep = reserves
                                                ? managerVariantService.restoreStockForOrder(item.getId(), item.getProductVariantId(), item.getQuantity())
                                                : Mono.empty();
                                        return stockStep.then(orderItemRepository.deleteById(id));
                                    }))
                            .then();

                    Mono<Void> updatesMono = Flux.fromIterable(updates)
                            .concatMap(u -> orderItemRepository.findById(u.getId())
                                    .switchIfEmpty(Mono.error(new ResourceNotFoundException("OrderItem not found with id: " + u.getId())))
                                    .flatMap(item -> {
                                        if (!orderId.equals(item.getOrderId())) {
                                            return Mono.error(new IllegalArgumentException("OrderItem " + u.getId() + " does not belong to order " + orderId));
                                        }
                                        u.setOrderId(orderId);
                                        Mono<Void> stockAdjustment = Mono.empty();
                                        if (reserves) {
                                            if (!Objects.equals(item.getProductVariantId(), u.getProductVariantId())) {
                                                stockAdjustment = managerVariantService.restoreStockForOrder(item.getId(), item.getProductVariantId(), item.getQuantity())
                                                        .then(managerVariantService.deductStockForOrder(u.getProductVariantId(), u.getQuantity(), item.getId()));
                                            } else {
                                                int diff = u.getQuantity() - item.getQuantity();
                                                if (diff > 0) {
                                                    stockAdjustment = managerVariantService.deductStockForOrder(item.getProductVariantId(), diff, item.getId());
                                                } else if (diff < 0) {
                                                    stockAdjustment = managerVariantService.restoreStockForOrder(item.getId(), item.getProductVariantId(), Math.abs(diff));
                                                }
                                            }
                                        }
                                        return stockAdjustment.then(Mono.defer(() -> {
                                            managerOrderItemMapper.updateEntity(u, item);
                                            return orderItemRepository.save(item);
                                        }));
                                    }))
                            .then();

                    Mono<Void> createsMono = Flux.fromIterable(creates)
                            .concatMap(c -> {
                                c.setOrderId(orderId);
                                return orderItemRepository.save(managerOrderItemMapper.toEntity(c))
                                        .flatMap(saved -> (reserves
                                                ? managerVariantService.deductStockForOrder(saved.getProductVariantId(), saved.getQuantity(), saved.getId())
                                                : Mono.<Void>empty()).thenReturn(saved));
                            })
                            .then();

                    return deletesMono
                            .then(updatesMono)
                            .then(createsMono)
                            .then(orderItemRepository.findStructuredByOrderId(orderId).collectList());
                });
    }

    @Transactional
    public Mono<Void> delete(Long id) {
        return orderItemRepository.findById(id)
                .switchIfEmpty(Mono.error(new ResourceNotFoundException("OrderItem not found with id: " + id)))
                .flatMap(item -> orderReservesStock(item.getOrderId())
                        .flatMap(reserves -> {
                            Mono<Void> stockStep = reserves
                                    ? managerVariantService.restoreStockForOrder(item.getId(), item.getProductVariantId(), item.getQuantity())
                                    : Mono.empty();
                            return stockStep.then(orderItemRepository.deleteById(id));
                        }));
    }

    public Mono<ManagerPageResponse<ManagerProductOrderResponse>> getOrdersByProduct(
            Long productId, String name, Long orderStatusId, PageRequest pageable) {

        String normalized = normalizeSearch(name);

        Mono<Long> total = orderItemRepository.countOrdersByProduct(productId, normalized, orderStatusId);

        Mono<List<ManagerProductOrderResponse>> content = orderItemRepository
                .findOrdersByProduct(productId, normalized, orderStatusId,
                        pageable.getPageSize(), pageable.getOffset())
                .collectList()
                .flatMap(rows -> {
                    if (rows.isEmpty()) return Mono.just(List.<ManagerProductOrderResponse>of());

                    List<Long> ids = rows.stream().map(ManagerProductOrderRow::orderId).toList();

                    return orderItemRepository.findProductItemsByOrderIds(productId, ids)
                            .collectList()
                            .map(items -> {
                                Map<Long, List<ManagerProductOrderVariantResponse>> byOrder = items.stream()
                                        .collect(Collectors.groupingBy(ManagerProductOrderVariantResponse::orderId));

                                return rows.stream()
                                        .map(r -> new ManagerProductOrderResponse(
                                                r.orderId(), r.orderCode(), r.customerName(),
                                                r.customerAddress(), r.orderStatusId(), r.createdAt(),
                                                byOrder.getOrDefault(r.orderId(), List.of())))
                                        .toList();
                            });
                });

        return Mono.zip(content, total)
                .map(t -> ManagerPageResponse.of(
                        t.getT1(), pageable.getPageNumber(), pageable.getPageSize(), t.getT2()));
    }

    /** Solo letras y números, en minúsculas. Devuelve null si no queda nada. */
    private static String normalizeSearch(String raw) {
        if (raw == null) return null;
        String s = raw.replaceAll("[\\s\\p{Z}\\u200B\\uFEFF]+", "").toLowerCase();
        if (s.isEmpty()) return null;
        return s.replaceAll("([\\\\%_])", "\\\\$1"); // \ % _ → literales
    }
}
