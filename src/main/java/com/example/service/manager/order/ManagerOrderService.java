package com.example.service.manager.order;

import com.example.dto.manager.request.order.ManagerOrderRequest;
import com.example.dto.manager.response.order.ManagerOrderCalendarResponse;
import com.example.dto.manager.response.order.ManagerOrderResponse;
import com.example.dto.manager.response.order.ManagerOrderStockCheckResponse;
import com.example.dto.manager.response.order_item.ManagerOrderItemResponseStructured;
import com.example.dto.manager.response.order_status.ManagerOrderStatusResponse;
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
import org.springframework.r2dbc.core.DatabaseClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.math.BigDecimal;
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

    @Autowired
    private DatabaseClient databaseClient;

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
        return search(q, excludeOrderId, null, null, limit);
    }

    public Flux<ManagerOrderResponse> search(
            String q,
            Long excludeOrderId,
            Long preferredCustomerId,
            String preferredCustomerName,
            int limit
    ) {
        String normalized = (q == null || q.isBlank()) ? null : q.trim();
        String cleanPreferredName = (preferredCustomerName == null || preferredCustomerName.isBlank())
                ? null
                : preferredCustomerName.trim().toLowerCase();
        String compactPreferredName = cleanPreferredName != null ? cleanPreferredName.replace(" ", "") : null;
        int safeLimit = Math.min(Math.max(limit, 1), 30);

        StringBuilder where = new StringBuilder(" WHERE 1=1 ");
        if (excludeOrderId != null) {
            where.append(" AND o.id <> :excludeOrderId ");
        }
        if (normalized != null) {
            where.append("""
                     AND (
                         CAST(o.id AS TEXT) LIKE :qLike
                         OR LOWER(COALESCE(o.order_code, '')) LIKE :qLike
                         OR LOWER(REPLACE(COALESCE(o.customer_name, ''), ' ', '')) LIKE :qCompactLike
                         OR LOWER(REPLACE(COALESCE(o.customer_alias, ''), ' ', '')) LIKE :qCompactLike
                         OR LOWER(REPLACE(COALESCE(o.dni, ''), ' ', '')) LIKE :qCompactLike
                     )
                    """);
        }

        // Prioridad: 1) Mismo cliente (por ID o nombre exacto), 2) Coincidencia parcial de nombre, 3) Otras órdenes
        StringBuilder priorityExpr = new StringBuilder("CASE ");
        if (preferredCustomerId != null && compactPreferredName != null) {
            priorityExpr.append("""
                    WHEN o.customer_id = :preferredCustomerId
                      OR LOWER(REPLACE(COALESCE(o.customer_name, ''), ' ', '')) = :preferredNameCompact THEN 0
                    WHEN LOWER(REPLACE(COALESCE(o.customer_name, ''), ' ', '')) LIKE :preferredNameLike
                      OR LOWER(REPLACE(COALESCE(o.customer_alias, ''), ' ', '')) LIKE :preferredNameLike THEN 1
                    """);
        } else if (preferredCustomerId != null) {
            priorityExpr.append(" WHEN o.customer_id = :preferredCustomerId THEN 0 ");
        } else if (compactPreferredName != null) {
            priorityExpr.append("""
                    WHEN LOWER(REPLACE(COALESCE(o.customer_name, ''), ' ', '')) = :preferredNameCompact THEN 0
                    WHEN LOWER(REPLACE(COALESCE(o.customer_name, ''), ' ', '')) LIKE :preferredNameLike
                      OR LOWER(REPLACE(COALESCE(o.customer_alias, ''), ' ', '')) LIKE :preferredNameLike THEN 1
                    """);
        }
        priorityExpr.append(" ELSE 2 END ");

        String sql = """
                SELECT
                    o.id,
                    o.customer_id,
                    o.customer_name,
                    o.customer_alias,
                    o.customer_address,
                    o.size,
                    o.dni,
                    o.shipper,
                    o.description,
                    o.order_code,
                    o.order_status_id,
                    o.cost_total,
                    o.total,
                    o.public_token,
                    o.expires_at,
                    o.scheduled_send_at,
                    o.created_at,
                    o.updated_at,
                    os.code AS status_code,
                    os.description AS status_description,
                    os.hex_color AS status_hex_color,
                    os.reserves_stock AS status_reserves_stock
                FROM orders o
                LEFT JOIN order_status os ON os.id = o.order_status_id
                """ + where + " ORDER BY " + priorityExpr + " ASC, o.created_at DESC NULLS LAST, o.id DESC LIMIT :limit ";

        DatabaseClient.GenericExecuteSpec spec = databaseClient.sql(sql).bind("limit", safeLimit);
        if (excludeOrderId != null) {
            spec = spec.bind("excludeOrderId", excludeOrderId);
        }
        if (normalized != null) {
            spec = spec.bind("qLike", "%" + normalized.toLowerCase() + "%")
                    .bind("qCompactLike", "%" + normalized.replace(" ", "").toLowerCase() + "%");
        }
        if (preferredCustomerId != null) {
            spec = spec.bind("preferredCustomerId", preferredCustomerId);
        }
        if (compactPreferredName != null) {
            spec = spec.bind("preferredNameCompact", compactPreferredName)
                    .bind("preferredNameLike", "%" + compactPreferredName + "%");
        }

        return spec.map((row, meta) -> {
            ManagerOrderResponse resp = new ManagerOrderResponse();
            resp.setId(row.get("id", Long.class));
            resp.setCustomerId(row.get("customer_id", Long.class));
            resp.setCustomerName(row.get("customer_name", String.class));
            resp.setCustomerAlias(row.get("customer_alias", String.class));
            resp.setCustomerAddress(row.get("customer_address", String.class));
            resp.setSize(row.get("size", String.class));
            resp.setDni(row.get("dni", String.class));
            resp.setShipper(row.get("shipper", String.class));
            resp.setDescription(row.get("description", String.class));
            resp.setOrderCode(row.get("order_code", String.class));
            Long statusId = row.get("order_status_id", Long.class);
            resp.setOrderStatusId(statusId);
            resp.setCostTotal(row.get("cost_total", BigDecimal.class));
            resp.setTotal(row.get("total", BigDecimal.class));
            resp.setPublicToken(row.get("public_token", String.class));
            resp.setExpiresAt(row.get("expires_at", LocalDateTime.class));
            resp.setScheduledSendAt(row.get("scheduled_send_at", LocalDateTime.class));
            resp.setCreatedAt(row.get("created_at", LocalDateTime.class));
            resp.setUpdatedAt(row.get("updated_at", LocalDateTime.class));
            if (statusId != null) {
                ManagerOrderStatusResponse st = new ManagerOrderStatusResponse();
                st.setId(statusId);
                st.setCode(row.get("status_code", String.class));
                st.setDescription(row.get("status_description", String.class));
                st.setHexColor(row.get("status_hex_color", String.class));
                st.setReservesStock(row.get("status_reserves_stock", Boolean.class));
                resp.setOrderStatus(st);
            }
            return resp;
        }).all();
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
