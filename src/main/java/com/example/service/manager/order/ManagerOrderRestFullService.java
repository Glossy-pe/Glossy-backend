package com.example.service.manager.order;

import com.example.dto.admin.response.order.OrderResponseFull;
import com.example.dto.admin.response.page.PageResponse;
import com.example.dto.manager.response.order.ManagerOrderResponseFull;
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
import org.springframework.stereotype.Service;
import reactor.core.publisher.Mono;

import java.math.BigDecimal;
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