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
import com.example.service.discount.DiscountCampaignService;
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

    @Autowired
    private DiscountCampaignService discountCampaignService;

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

        Mono<Optional<DiscountCampaignService.ActiveAutoDiscount>> autoDiscountMono = discountCampaignService
                .getBestActiveAutoWebDiscount()
                .map(Optional::of)
                .defaultIfEmpty(Optional.empty());

        return Mono.zip(quoteStatusMono, linkedCustomerMono, autoDiscountMono).flatMap(tuple -> {
                OrderStatus quoteStatus = tuple.getT1();
                Optional<Customer> linkedCustomer = tuple.getT2();
                Optional<DiscountCampaignService.ActiveAutoDiscount> autoDiscount = tuple.getT3();
                BigDecimal autoPercent = autoDiscount.map(DiscountCampaignService.ActiveAutoDiscount::percent).orElse(BigDecimal.ZERO);

                return Flux.fromIterable(validItems)
                        .concatMap(reqItem -> variantRepository.findById(reqItem.getProductVariantId())
                                .filter(v -> !Boolean.TRUE.equals(v.getDeleted()))
                                .switchIfEmpty(Mono.error(new ResponseStatusException(
                                        HttpStatus.BAD_REQUEST, "Variante no encontrada: " + reqItem.getProductVariantId())))
                                .flatMap(variant -> resolveQuotePricing(variant, reqItem.getSaleTemplateId(), autoPercent)
                                        .map(pricing -> new ResolvedQuoteItem(
                                                variant,
                                                Math.min(reqItem.getQuantity(), 50),
                                                pricing.basePrice(),
                                                pricing.autoPrice(),
                                                pricing.templateApplied())))
                        )
                        .collectList()
                        .flatMap(resolved -> {
                            BigDecimal costTotal = BigDecimal.ZERO;
                            BigDecimal eligibleBaseSubtotal = BigDecimal.ZERO;
                            BigDecimal eligibleAutoSubtotal = BigDecimal.ZERO;
                            for (ResolvedQuoteItem r : resolved) {
                                BigDecimal qty = BigDecimal.valueOf(r.quantity());
                                BigDecimal unitCost = r.variant().getCost() != null ? r.variant().getCost() : BigDecimal.ZERO;
                                costTotal = costTotal.add(unitCost.multiply(qty));
                                if (!r.templateApplied()) {
                                    eligibleBaseSubtotal = eligibleBaseSubtotal.add(r.basePrice().multiply(qty));
                                    eligibleAutoSubtotal = eligibleAutoSubtotal.add(r.autoPrice().multiply(qty));
                                }
                            }

                            String rawCoupon = request.getCouponCode();
                            Mono<Optional<DiscountCampaignService.CouponValidationResult>> couponMono =
                                    (rawCoupon != null && !rawCoupon.isBlank())
                                            ? discountCampaignService.validateCoupon(rawCoupon, eligibleBaseSubtotal).map(Optional::of)
                                            : Mono.just(Optional.empty());

                            final BigDecimal finalCostTotal = costTotal;
                            final BigDecimal finalEligibleBaseSubtotal = eligibleBaseSubtotal;
                            final BigDecimal finalEligibleAutoSubtotal = eligibleAutoSubtotal;

                            return couponMono.flatMap(couponOpt -> {
                                List<OrderItem> eligibleBaseDraft = new ArrayList<>();
                                List<OrderItem> eligibleAutoDraft = new ArrayList<>();
                                List<OrderItem> templateDraft = new ArrayList<>();

                                for (ResolvedQuoteItem r : resolved) {
                                    for (int u = 0; u < r.quantity(); u++) {
                                        if (r.templateApplied()) {
                                            templateDraft.add(newDraftItem(r.variant().getId(), r.autoPrice()));
                                        } else {
                                            eligibleAutoDraft.add(newDraftItem(r.variant().getId(), r.autoPrice()));
                                            eligibleBaseDraft.add(newDraftItem(r.variant().getId(), r.basePrice()));
                                        }
                                    }
                                }

                                // No acumulable: comparamos (cupón sobre precio base original) vs (descuento automático sobre precio base)
                                boolean couponWon = false;
                                List<OrderItem> chosenEligibleItems = eligibleAutoDraft;
                                if (couponOpt.isPresent() && !eligibleBaseDraft.isEmpty()) {
                                    DiscountCampaignService.CouponValidationResult coupon = couponOpt.get();
                                    applyCouponToDraftItems(eligibleBaseDraft, finalEligibleBaseSubtotal, coupon.discountAmount());
                                    BigDecimal couponEligibleTotal = sumDraftItems(eligibleBaseDraft);
                                    if (couponEligibleTotal.compareTo(finalEligibleAutoSubtotal) < 0) {
                                        chosenEligibleItems = eligibleBaseDraft;
                                        couponWon = true;
                                    }
                                }

                                List<OrderItem> draftItems = new ArrayList<>(chosenEligibleItems.size() + templateDraft.size());
                                draftItems.addAll(chosenEligibleItems);
                                draftItems.addAll(templateDraft);

                                BigDecimal finalTotal = sumDraftItems(draftItems);
                                final boolean finalCouponWon = couponWon;

                                List<String> notes = new ArrayList<>();
                                if (finalCouponWon && couponOpt.isPresent()) {
                                    DiscountCampaignService.CouponValidationResult c = couponOpt.get();
                                    notes.add("Cupón " + c.code() + " sobre precio base (-S/ " + c.discountAmount().setScale(2, RoundingMode.HALF_UP) + ")");
                                } else if (autoDiscount.isPresent() && !eligibleAutoDraft.isEmpty()) {
                                    DiscountCampaignService.ActiveAutoDiscount d = autoDiscount.get();
                                    notes.add(("WEB".equalsIgnoreCase(d.kind()) ? "Promo Web" : "Promo Global")
                                            + ": " + d.name() + " (-" + d.percent().stripTrailingZeros().toPlainString() + "%)");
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
                                if (!notes.isEmpty()) {
                                    order.setDescription(String.join(" · ", notes));
                                }
                                order.setOrderCode("ORD-" + UUID.randomUUID().toString().substring(0, 8).toUpperCase());
                                order.setPublicToken(UUID.randomUUID().toString());
                                order.setOrderStatusId(quoteStatus.getId());
                                order.setTotal(finalTotal);
                                order.setCostTotal(finalCostTotal);
                                order.setExpiresAt(LocalDateTime.now().plusDays(30));

                                return orderRepository.save(order)
                                        .flatMap(savedOrder -> {
                                            draftItems.forEach(item -> item.setOrderId(savedOrder.getId()));
                                            Mono<Void> incrementCoupon = (finalCouponWon && couponOpt.isPresent())
                                                    ? discountCampaignService.incrementCouponUse(couponOpt.get().couponId())
                                                    : Mono.empty();
                                            return orderItemRepository.saveAll(draftItems)
                                                    .then(incrementCoupon)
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
        });
    }

    private OrderItem newDraftItem(Long variantId, BigDecimal unitPrice) {
        OrderItem item = new OrderItem();
        item.setProductVariantId(variantId);
        item.setQuantity(1);
        item.setUnitPrice(unitPrice);
        item.setAmountPaid(BigDecimal.ZERO);
        item.setIsPaid(false);
        item.setIsPacked(false);
        return item;
    }

    private BigDecimal sumDraftItems(List<OrderItem> items) {
        return items.stream()
                .map(i -> i.getUnitPrice() != null ? i.getUnitPrice() : BigDecimal.ZERO)
                .reduce(BigDecimal.ZERO, BigDecimal::add)
                .setScale(2, RoundingMode.HALF_UP);
    }

    private void applyCouponToDraftItems(List<OrderItem> items, BigDecimal preTotal, BigDecimal discountAmount) {
        if (items.isEmpty() || preTotal == null || preTotal.compareTo(BigDecimal.ZERO) <= 0
                || discountAmount == null || discountAmount.compareTo(BigDecimal.ZERO) <= 0) {
            return;
        }
        BigDecimal remainingDiscount = discountAmount.min(preTotal).setScale(2, RoundingMode.HALF_UP);
        for (int i = 0; i < items.size(); i++) {
            OrderItem item = items.get(i);
            BigDecimal price = item.getUnitPrice() != null ? item.getUnitPrice() : BigDecimal.ZERO;
            BigDecimal itemDiscount;
            if (i == items.size() - 1) {
                itemDiscount = remainingDiscount.min(price);
            } else {
                itemDiscount = price.multiply(discountAmount)
                        .divide(preTotal, 2, RoundingMode.HALF_UP)
                        .min(price)
                        .min(remainingDiscount);
            }
            item.setUnitPrice(price.subtract(itemDiscount).max(BigDecimal.ZERO).setScale(2, RoundingMode.HALF_UP));
            remainingDiscount = remainingDiscount.subtract(itemDiscount).max(BigDecimal.ZERO);
        }
    }

    private Mono<ResolvedPricing> resolveQuotePricing(ProductVariant variant, Long saleTemplateId, BigDecimal autoWebPercent) {
        BigDecimal basePrice = variant.getPrice() != null ? variant.getPrice().setScale(2, RoundingMode.HALF_UP) : BigDecimal.ZERO;
        BigDecimal autoPrice = resolveEffectivePrice(variant, autoWebPercent);
        if (saleTemplateId == null) {
            return Mono.just(new ResolvedPricing(basePrice, autoPrice, false));
        }
        return saleTemplateService.getByProductId(variant.getProductId())
                .filter(tpl -> saleTemplateId.equals(tpl.getId()) && Boolean.TRUE.equals(tpl.getActive()))
                .filter(tpl -> tpl.getItems() != null && tpl.getItems().stream()
                        .anyMatch(item -> variant.getId().equals(item.getVariantId())))
                .next()
                .map(tpl -> new ResolvedPricing(
                        basePrice,
                        tpl.getUnitPrice() != null ? tpl.getUnitPrice().setScale(2, RoundingMode.HALF_UP) : autoPrice,
                        true))
                .defaultIfEmpty(new ResolvedPricing(basePrice, autoPrice, false));
    }

    private BigDecimal resolveEffectivePrice(ProductVariant variant, BigDecimal autoWebPercent) {
        BigDecimal base = variant.getPrice() != null ? variant.getPrice() : BigDecimal.ZERO;
        BigDecimal pct = variant.getDiscountPercent();
        LocalDateTime now = LocalDateTime.now();
        boolean variantActive = pct != null && pct.compareTo(BigDecimal.ZERO) > 0
                && (variant.getDiscountStartAt() == null || !now.isBefore(variant.getDiscountStartAt()))
                && (variant.getDiscountEndAt() == null || !now.isAfter(variant.getDiscountEndAt()));

        BigDecimal effectivePercent = variantActive ? pct : BigDecimal.ZERO;
        if (autoWebPercent != null && autoWebPercent.compareTo(effectivePercent) > 0) {
            effectivePercent = autoWebPercent;
        }
        if (effectivePercent.compareTo(BigDecimal.ZERO) <= 0) {
            return base;
        }
        BigDecimal multiplier = BigDecimal.ONE.subtract(effectivePercent.divide(BigDecimal.valueOf(100), 6, RoundingMode.HALF_UP));
        return base.multiply(multiplier).setScale(2, RoundingMode.HALF_UP).max(BigDecimal.ZERO);
    }

    private record ResolvedPricing(BigDecimal basePrice, BigDecimal autoPrice, boolean templateApplied) {}
    private record ResolvedQuoteItem(ProductVariant variant, int quantity, BigDecimal basePrice, BigDecimal autoPrice, boolean templateApplied) {}
}
