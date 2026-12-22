package com.example.service.guest.order;

import com.example.dto.admin.response.page.PageResponse;
import com.example.dto.guest.request.order.GuestQuoteOrderRequest;
import com.example.dto.guest.response.order.GuestOrderResponseFull;
import com.example.dto.guest.response.order.GuestQuoteOrderResponse;
import com.example.dto.guest.response.order_item.GuestOrderItemResponseFull;
import com.example.dto.manager.response.order.ManagerOrderResponseFull;
import com.example.dto.manager.response.order_item.ManagerOrderItemResponseFull;
import com.example.entity.Customer;
import com.example.entity.Order;
import com.example.entity.OrderItem;
import com.example.entity.OrderStatus;
import com.example.entity.ProductVariant;
import com.example.exception.ResourceNotFoundException;
import com.example.mapper.guest.GuestOrderItemMapper;
import com.example.mapper.guest.GuestOrderMapper;
import com.example.mapper.guest.GuestOrderStatusMapper;
import com.example.mapper.manager.ManagerOrderItemMapper;
import com.example.mapper.manager.ManagerOrderMapper;
import com.example.mapper.manager.ManagerOrderStatusMapper;
import com.example.repository.CustomerRepository;
import com.example.repository.OrderItemRepository;
import com.example.repository.OrderRepository;
import com.example.repository.OrderStatusRepository;
import com.example.repository.VariantRepository;
import com.example.service.guest.product.GuestProductRestFullService;
import com.example.service.guest.variant.GuestVariantRestFullService;
import com.example.service.manager.sale.ManagerSaleTemplateService;
import com.example.service.manager.variant.ManagerVariantRestFullService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Pageable;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

@Service
public class GuestOrderRestFullService {

    @Autowired
    private CustomerRepository customerRepository;
    @Autowired
    private OrderRepository orderRepository;
    @Autowired
    private OrderItemRepository orderItemRepository;
    @Autowired
    private OrderStatusRepository orderStatusRepository;
    @Autowired
    private VariantRepository variantRepository;
    @Autowired
    private GuestOrderMapper managerOrderMapper;
    @Autowired
    private GuestOrderStatusMapper managerOrderStatusMapper;
    @Autowired
    private GuestOrderItemMapper managerOrderItemMapper;
    @Autowired
    private GuestVariantRestFullService managerVariantRestFullService;

    @Autowired
    private GuestProductRestFullService guestProductRestFullService;

    @Autowired
    private ManagerSaleTemplateService saleTemplateService;

    public Mono<GuestOrderResponseFull> getOrderByIdFull(Long id) {
        return orderRepository.findById(id)
                .switchIfEmpty(Mono.error(new ResourceNotFoundException("Order not found with id: " + id)))
                .flatMap(this::buildFullOrder);
    }

    public Mono<List<GuestOrderResponseFull>> getOrdersForGuestAccount(String username, String email) {
        String normUser = (username == null || username.isBlank()) ? null : username.trim();
        String normEmail = (email == null || email.isBlank()) ? null : email.trim();
        if (normUser == null && normEmail == null) {
            return Mono.just(List.of());
        }
        return customerRepository.findByGuestAccount(normUser, normEmail)
                .flatMap(customer -> orderRepository.findByCustomerIdOrderByIdDesc(customer.getId()))
                .collectList()
                .flatMap(rawOrders -> {
                    Map<Long, Order> unique = new LinkedHashMap<>();
                    rawOrders.stream()
                            .sorted(Comparator.comparing(Order::getId, Comparator.nullsLast(Comparator.reverseOrder())))
                            .forEach(o -> unique.putIfAbsent(o.getId(), o));
                    return Flux.fromIterable(unique.values())
                            .flatMapSequential(this::buildFullOrder)
                            .collectList();
                });
    }

    private Mono<GuestOrderResponseFull> buildFullOrder(Order order) {
        return orderItemRepository.findByOrderId(order.getId())
                .flatMap(item -> {
                    GuestOrderItemResponseFull itemFull = managerOrderItemMapper.toResponseFull(item);
                    return managerVariantRestFullService.getById(item.getProductVariantId())
                            .flatMap(variant -> {
                                itemFull.setVariant(variant);
                                return guestProductRestFullService.getById(variant.getProductId())
                                        .doOnNext(itemFull::setProduct)
                                        .onErrorResume(e -> Mono.empty())
                                        .thenReturn(itemFull);
                            })
                            .onErrorResume(e -> Mono.empty())
                            .thenReturn(itemFull);
                })
                .collectList()
                .flatMap(items -> {
                    GuestOrderResponseFull response = managerOrderMapper.toResponseFull(order);
                    response.setItems(items);
                    BigDecimal total = calculateTotal(items);
                    response.setTotal(total);
                    BigDecimal paidAmount = items.stream()
                            .map(i -> i.getAmountPaid() != null ? i.getAmountPaid() : BigDecimal.ZERO)
                            .reduce(BigDecimal.ZERO, BigDecimal::add);
                    response.setPaid(!items.isEmpty() && total.compareTo(BigDecimal.ZERO) > 0 && paidAmount.compareTo(total) >= 0);
                    response.setPacked(!items.isEmpty() && items.stream().allMatch(i -> Boolean.TRUE.equals(i.getIsPacked())));

                    if (order.getOrderStatusId() == null) {
                        response.setOrderStatus(null);
                        return Mono.just(response);
                    }

                    return orderStatusRepository.findById(order.getOrderStatusId())
                            .map(managerOrderStatusMapper::toResponse)
                            .doOnNext(response::setOrderStatus)
                            .thenReturn(response);
                });
    }


    private BigDecimal calculateTotal(List<GuestOrderItemResponseFull> items) {
        return items.stream()
                .map(i -> i.getUnitPrice() != null
                        ? i.getUnitPrice().multiply(BigDecimal.valueOf(i.getQuantity()))
                        : BigDecimal.ZERO)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    public Mono<GuestOrderResponseFull> getOrderByToken(String token) {
        return orderRepository.findByPublicToken(token)
                .switchIfEmpty(Mono.error(new ResourceNotFoundException("Order not found")))
                .flatMap(order -> {
                    if (order.getExpiresAt() == null || order.getExpiresAt().isBefore(LocalDateTime.now())) {
                        return Mono.error(new ResourceNotFoundException("Order link has expired or is inactive"));
                    }
                    return getOrderByIdFull(order.getId());
                });
    }

    @Transactional
    public Mono<GuestQuoteOrderResponse> createQuoteOrder(GuestQuoteOrderRequest request) {
        return createQuoteOrder(request, null, null);
    }

    @Transactional
    public Mono<GuestQuoteOrderResponse> createQuoteOrder(
            GuestQuoteOrderRequest request,
            String guestUsername,
            String guestEmail
    ) {
        if (request == null || request.getItems() == null || request.getItems().isEmpty()) {
            return Mono.error(new ResponseStatusException(HttpStatus.BAD_REQUEST, "El carrito está vacío."));
        }

        List<GuestQuoteOrderRequest.Item> validItems = request.getItems().stream()
                .filter(i -> i != null && i.getProductVariantId() != null && i.getQuantity() != null && i.getQuantity() > 0)
                .toList();
        if (validItems.isEmpty()) {
            return Mono.error(new ResponseStatusException(HttpStatus.BAD_REQUEST, "No hay artículos válidos para cotizar."));
        }

        Mono<OrderStatus> quoteStatusMono = orderStatusRepository.findByCode("QUOTE")
                .switchIfEmpty(orderStatusRepository.findAll()
                        .filter(s -> Boolean.FALSE.equals(s.getReservesStock()))
                        .next())
                .switchIfEmpty(Mono.error(new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR, "No se encontró el estado QUOTE.")));

        Mono<Optional<Customer>> linkedCustomerMono = ((guestUsername != null && !guestUsername.isBlank()) || (guestEmail != null && !guestEmail.isBlank()))
                ? customerRepository.findByGuestAccount(guestUsername, guestEmail).next().map(Optional::of).defaultIfEmpty(Optional.empty())
                : Mono.just(Optional.empty());

        return Mono.zip(quoteStatusMono, linkedCustomerMono).flatMap(tuple -> {
                OrderStatus quoteStatus = tuple.getT1();
                Optional<Customer> linkedCustomer = tuple.getT2();
                return Flux.fromIterable(validItems)
                        .concatMap(reqItem -> variantRepository.findById(reqItem.getProductVariantId())
                                .filter(v -> !Boolean.TRUE.equals(v.getDeleted()))
                                .switchIfEmpty(Mono.error(new ResponseStatusException(
                                        HttpStatus.BAD_REQUEST, "Variante no encontrada: " + reqItem.getProductVariantId())))
                                .flatMap(variant -> resolveUnitPrice(variant, reqItem.getSaleTemplateId())
                                        .map(price -> new ResolvedQuoteItem(variant, Math.min(reqItem.getQuantity(), 50), price)))
                        )
                        .collectList()
                        .flatMap(resolved -> {
                            BigDecimal total = BigDecimal.ZERO;
                            BigDecimal costTotal = BigDecimal.ZERO;
                            for (ResolvedQuoteItem r : resolved) {
                                BigDecimal qty = BigDecimal.valueOf(r.quantity());
                                total = total.add(r.unitPrice().multiply(qty));
                                BigDecimal unitCost = r.variant().getCost() != null ? r.variant().getCost() : BigDecimal.ZERO;
                                costTotal = costTotal.add(unitCost.multiply(qty));
                            }

                            Order order = new Order();
                            if (linkedCustomer.isPresent()) {
                                Customer c = linkedCustomer.get();
                                order.setCustomerId(c.getId());
                                order.setCustomerName(c.getName() != null && !c.getName().isBlank() ? c.getName() : "Cliente Web");
                                order.setCustomerAlias(c.getAlias());
                                order.setCustomerAddress(c.getAddress());
                                order.setDni(c.getDni());
                            } else {
                                order.setCustomerName("Cliente Web");
                            }
                            order.setOrderCode("ORD-" + UUID.randomUUID().toString().substring(0, 8).toUpperCase());
                            order.setPublicToken(UUID.randomUUID().toString());
                            order.setOrderStatusId(quoteStatus.getId());
                            order.setTotal(total);
                            order.setCostTotal(costTotal);
                            order.setExpiresAt(LocalDateTime.now().plusDays(30));

                            return orderRepository.save(order)
                                    .flatMap(savedOrder -> {
                                        List<OrderItem> toSave = new ArrayList<>();
                                        for (ResolvedQuoteItem r : resolved) {
                                            for (int u = 0; u < r.quantity(); u++) {
                                                OrderItem item = new OrderItem();
                                                item.setOrderId(savedOrder.getId());
                                                item.setProductVariantId(r.variant().getId());
                                                item.setQuantity(1);
                                                item.setUnitPrice(r.unitPrice());
                                                item.setAmountPaid(BigDecimal.ZERO);
                                                item.setIsPaid(false);
                                                item.setIsPacked(false);
                                                toSave.add(item);
                                            }
                                        }
                                        return orderItemRepository.saveAll(toSave)
                                                .then(Mono.just(GuestQuoteOrderResponse.builder()
                                                        .id(savedOrder.getId())
                                                        .orderCode(savedOrder.getOrderCode())
                                                        .publicToken(savedOrder.getPublicToken())
                                                        .total(savedOrder.getTotal())
                                                        .expiresAt(savedOrder.getExpiresAt())
                                                        .build()));
                                    });
                        });
        });
    }

    private Mono<BigDecimal> resolveUnitPrice(ProductVariant variant, Long saleTemplateId) {
        BigDecimal standardPrice = resolveEffectivePrice(variant);
        if (saleTemplateId == null) {
            return Mono.just(standardPrice);
        }
        return saleTemplateService.getByProductId(variant.getProductId())
                .filter(tpl -> saleTemplateId.equals(tpl.getId()) && Boolean.TRUE.equals(tpl.getActive()))
                .filter(tpl -> tpl.getItems() != null && tpl.getItems().stream()
                        .anyMatch(item -> variant.getId().equals(item.getVariantId())))
                .next()
                .map(tpl -> tpl.getUnitPrice() != null ? tpl.getUnitPrice().setScale(2, RoundingMode.HALF_UP) : standardPrice)
                .defaultIfEmpty(standardPrice);
    }

    private BigDecimal resolveEffectivePrice(ProductVariant variant) {
        BigDecimal base = variant.getPrice() != null ? variant.getPrice() : BigDecimal.ZERO;
        BigDecimal pct = variant.getDiscountPercent();
        if (pct == null || pct.compareTo(BigDecimal.ZERO) <= 0) {
            return base;
        }
        LocalDateTime now = LocalDateTime.now();
        boolean afterStart = variant.getDiscountStartAt() == null || !now.isBefore(variant.getDiscountStartAt());
        boolean beforeEnd = variant.getDiscountEndAt() == null || !now.isAfter(variant.getDiscountEndAt());
        if (!afterStart || !beforeEnd) {
            return base;
        }
        BigDecimal multiplier = BigDecimal.ONE.subtract(pct.divide(BigDecimal.valueOf(100), 6, RoundingMode.HALF_UP));
        return base.multiply(multiplier).setScale(2, RoundingMode.HALF_UP).max(BigDecimal.ZERO);
    }

    private record ResolvedQuoteItem(ProductVariant variant, int quantity, BigDecimal unitPrice) {}
}
