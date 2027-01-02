package com.example.service.manager.order;

import com.example.dto.admin.response.order.OrderResponseFull;
import com.example.dto.admin.response.page.PageResponse;
import com.example.dto.manager.response.order.ManagerOrderResponseFull;
import com.example.dto.manager.response.order.ManagerOrderSummaryResponse;
import com.example.dto.manager.response.order_item.ManagerOrderItemResponseFull;
import com.example.dto.manager.response.order_item.ManagerOrderItemResponseStructured;
import com.example.dto.manager.response.order_status.ManagerOrderStatusResponse;
import com.example.entity.Order;
import com.example.exception.ResourceNotFoundException;
import com.example.mapper.OrderItemMapper;
import com.example.mapper.OrderMapper;
import com.example.mapper.manager.ManagerOrderItemMapper;
import com.example.mapper.manager.ManagerOrderMapper;
import com.example.mapper.manager.ManagerOrderStatusMapper;
import com.example.repository.OrderItemRepository;
import com.example.repository.OrderRepository;
import com.example.repository.OrderStatusRepository;
import com.example.service.manager.variant.ManagerVariantRestFullService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Pageable;
import org.springframework.r2dbc.core.DatabaseClient;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Mono;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

@Service
public class ManagerOrderRestFullService {

    @Autowired
    private OrderRepository orderRepository;
    @Autowired
    private OrderItemRepository orderItemRepository;
    @Autowired
    private OrderStatusRepository orderStatusRepository;
    @Autowired
    private ManagerOrderMapper managerOrderMapper;
    @Autowired
    private ManagerOrderStatusMapper managerOrderStatusMapper;
    @Autowired
    private DatabaseClient databaseClient;

    public Mono<PageResponse<ManagerOrderSummaryResponse>> getAllOrderSummaries(
            String name,
            Long variantId,
            Long orderStatusId,
            Boolean isPaid,
            Boolean isPacked,
            Pageable pageable
    ) {
        int safePage = Math.max(pageable.getPageNumber(), 0);
        int safeSize = Math.min(Math.max(pageable.getPageSize(), 1), 60);
        long offset = (long) safePage * safeSize;
        String cleanName = (name != null && !name.trim().isEmpty())
                ? name.trim().replace(" ", "").toLowerCase()
                : null;

        StringBuilder where = new StringBuilder(" WHERE 1=1 ");
        if (cleanName != null) {
            where.append("""
                     AND (
                         LOWER(REPLACE(COALESCE(o.customer_name, ''), ' ', '')) LIKE :namePattern
                         OR LOWER(REPLACE(COALESCE(o.customer_alias, ''), ' ', '')) LIKE :namePattern
                         OR LOWER(REPLACE(COALESCE(o.customer_address, ''), ' ', '')) LIKE :namePattern
                         OR LOWER(REPLACE(COALESCE(o.dni, ''), ' ', '')) LIKE :namePattern
                         OR LOWER(REPLACE(COALESCE(o.description, ''), ' ', '')) LIKE :namePattern
                         OR CAST(o.id AS TEXT) = :rawName
                     )
                    """);
        }
        if (variantId != null) {
            where.append("""
                     AND EXISTS (
                         SELECT 1 FROM order_item oi_v
                         WHERE oi_v.order_id = o.id AND oi_v.product_variant_id = :variantId
                     )
                    """);
        }
        if (orderStatusId != null) {
            where.append(" AND o.order_status_id = :orderStatusId ");
        }
        if (isPaid != null) {
            where.append("""
                     AND (
                         SELECT COALESCE(SUM(oi_p.amount_paid), 0) >= COALESCE(SUM(COALESCE(oi_p.unit_price, 0) * oi_p.quantity), 0)
                         FROM order_item oi_p
                         WHERE oi_p.order_id = o.id
                     ) = :isPaid
                    """);
        }
        if (isPacked != null) {
            if (isPacked) {
                where.append(" AND NOT EXISTS (SELECT 1 FROM order_item oi_k WHERE oi_k.order_id = o.id AND oi_k.is_packed IS NOT TRUE) ");
            } else {
                where.append(" AND EXISTS (SELECT 1 FROM order_item oi_k WHERE oi_k.order_id = o.id AND oi_k.is_packed IS NOT TRUE) ");
            }
        }

        String countSql = "SELECT COUNT(*) AS total FROM orders o " + where;

        String dataSql = """
                SELECT
                    o.id,
                    o.order_code,
                    o.customer_id,
                    o.customer_name,
                    o.customer_alias,
                    o.customer_address,
                    o.size,
                    o.dni,
                    o.shipper,
                    o.description,
                    o.order_status_id,
                    o.created_at,
                    o.scheduled_send_at,
                    os.code AS status_code,
                    os.description AS status_description,
                    os.hex_color AS status_hex_color,
                    os.reserves_stock AS status_reserves_stock,
                    COALESCE(agg.total_amount, 0) AS total_amount,
                    COALESCE(agg.total_quantity, 0) AS total_quantity,
                    COALESCE(agg.packed_quantity, 0) AS packed_quantity,
                    COALESCE(agg.paid_amount, 0) AS paid_amount
                FROM orders o
                LEFT JOIN order_status os ON os.id = o.order_status_id
                LEFT JOIN LATERAL (
                    SELECT
                        COALESCE(SUM(COALESCE(oi.unit_price, 0) * COALESCE(oi.quantity, 0)), 0) AS total_amount,
                        COALESCE(SUM(COALESCE(oi.quantity, 0)), 0) AS total_quantity,
                        COALESCE(SUM(CASE WHEN oi.is_packed IS TRUE THEN COALESCE(oi.quantity, 0) ELSE 0 END), 0) AS packed_quantity,
                        COALESCE(SUM(COALESCE(oi.amount_paid, 0)), 0) AS paid_amount
                    FROM order_item oi
                    WHERE oi.order_id = o.id
                ) agg ON true
                """ + where + " ORDER BY o.id DESC LIMIT :limit OFFSET :offset ";

        DatabaseClient.GenericExecuteSpec countSpec = databaseClient.sql(countSql);
        DatabaseClient.GenericExecuteSpec dataSpec = databaseClient.sql(dataSql)
                .bind("limit", safeSize)
                .bind("offset", offset);

        if (cleanName != null) {
            String pattern = "%" + cleanName + "%";
            String raw = name.trim();
            countSpec = countSpec.bind("namePattern", pattern).bind("rawName", raw);
            dataSpec = dataSpec.bind("namePattern", pattern).bind("rawName", raw);
        }
        if (variantId != null) {
            countSpec = countSpec.bind("variantId", variantId);
            dataSpec = dataSpec.bind("variantId", variantId);
        }
        if (orderStatusId != null) {
            countSpec = countSpec.bind("orderStatusId", orderStatusId);
            dataSpec = dataSpec.bind("orderStatusId", orderStatusId);
        }
        if (isPaid != null) {
            countSpec = countSpec.bind("isPaid", isPaid);
            dataSpec = dataSpec.bind("isPaid", isPaid);
        }

        Mono<Long> totalMono = countSpec
                .map((row, meta) -> {
                    Number n = row.get("total", Number.class);
                    return n != null ? n.longValue() : 0L;
                })
                .one()
                .defaultIfEmpty(0L);

        Mono<List<ManagerOrderSummaryResponse>> itemsMono = dataSpec
                .map((row, meta) -> {
                    Long statusId = row.get("order_status_id", Long.class);
                    ManagerOrderStatusResponse status = null;
                    if (statusId != null) {
                        status = new ManagerOrderStatusResponse();
                        status.setId(statusId);
                        status.setCode(row.get("status_code", String.class));
                        status.setDescription(row.get("status_description", String.class));
                        status.setHexColor(row.get("status_hex_color", String.class));
                        status.setReservesStock(row.get("status_reserves_stock", Boolean.class));
                    }

                    Number totalQty = row.get("total_quantity", Number.class);
                    Number packedQty = row.get("packed_quantity", Number.class);
                    BigDecimal totalAmount = row.get("total_amount", BigDecimal.class);
                    BigDecimal paidAmount = row.get("paid_amount", BigDecimal.class);

                    return ManagerOrderSummaryResponse.builder()
                            .id(row.get("id", Long.class))
                            .orderCode(row.get("order_code", String.class))
                            .customerId(row.get("customer_id", Long.class))
                            .customerName(row.get("customer_name", String.class))
                            .customerAlias(row.get("customer_alias", String.class))
                            .customerAddress(row.get("customer_address", String.class))
                            .size(row.get("size", String.class))
                            .dni(row.get("dni", String.class))
                            .shipper(row.get("shipper", String.class))
                            .description(row.get("description", String.class))
                            .orderStatusId(statusId)
                            .orderStatus(status)
                            .createdAt(row.get("created_at", LocalDateTime.class))
                            .scheduledSendAt(row.get("scheduled_send_at", LocalDateTime.class))
                            .total(totalAmount != null ? totalAmount : BigDecimal.ZERO)
                            .totalQuantity(totalQty != null ? totalQty.intValue() : 0)
                            .packedQuantity(packedQty != null ? packedQty.intValue() : 0)
                            .paidAmount(paidAmount != null ? paidAmount : BigDecimal.ZERO)
                            .build();
                })
                .all()
                .collectList();

        return Mono.zip(totalMono, itemsMono)
                .map(tuple -> PageResponse.of(tuple.getT2(), safePage, safeSize, tuple.getT1()));
    }

    public Mono<ManagerOrderResponseFull> getOrderByIdFull(Long id) {
        return orderRepository.findById(id)
                .switchIfEmpty(Mono.error(new ResourceNotFoundException("Order not found with id: " + id)))
                .flatMap(order ->
                        orderItemRepository.findStructuredByOrderId(order.getId())
                                .collectList()
                                .flatMap(items -> buildOrderResponse(order, items))
                );
    }

    public Mono<PageResponse<ManagerOrderResponseFull>> getAllOrdersFull(
            String name,
            Long variantId,
            Long orderStatusId,
            Boolean isPaid,
            Boolean isPacked,
            Pageable pageable
    ) {
        return orderRepository.count(name, variantId, orderStatusId, isPaid, isPacked)
                .flatMap(total ->
                        orderRepository.findAllBy(
                                        name, variantId, orderStatusId,
                                        isPaid, isPacked,
                                        pageable.getPageSize(), pageable.getOffset()
                                )
                                .flatMapSequential(order ->
                                        orderItemRepository.findStructuredByOrderId(order.getId())
                                                .collectList()
                                                .flatMap(items -> buildOrderResponse(order, items))
                                )
                                .collectList()
                                .map(orders -> PageResponse.of(
                                        orders, pageable.getPageNumber(), pageable.getPageSize(), total
                                ))
                );
    }

    public Mono<List<ManagerOrderResponseFull>> getOrdersByCustomerIdFull(Long customerId) {
        return orderRepository.findByCustomerIdOrderByIdDesc(customerId)
                .flatMapSequential(order ->
                        orderItemRepository.findStructuredByOrderId(order.getId())
                                .collectList()
                                .flatMap(items -> buildOrderResponse(order, items))
                )
                .collectList();
    }

    private Mono<ManagerOrderResponseFull> buildOrderResponse(
            Order order, List<ManagerOrderItemResponseStructured> items
    ) {
        ManagerOrderResponseFull response = managerOrderMapper.toResponseFull(order);
        response.setItems(items);
        response.setTotal(calculateTotal(items));

        if (order.getOrderStatusId() == null) {
            return Mono.just(response);
        }

        return orderStatusRepository.findById(order.getOrderStatusId())
                .map(managerOrderStatusMapper::toResponse)
                .doOnNext(response::setOrderStatus)
                .thenReturn(response);
    }

    private BigDecimal calculateTotal(List<ManagerOrderItemResponseStructured> items) {
        return items.stream()
                .map(i -> i.getDefinedPrice() != null
                        ? i.getDefinedPrice().multiply(BigDecimal.valueOf(i.getQuantity()))
                        : BigDecimal.ZERO)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
    }
}