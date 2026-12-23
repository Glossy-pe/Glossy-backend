package com.example.controller.guest;

import com.example.service.discount.DiscountCampaignService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;
import reactor.core.publisher.Mono;

import java.math.BigDecimal;
import java.util.Map;

@RestController
@RequiredArgsConstructor
@RequestMapping("/guest/discounts")
public class GuestDiscountController {
    private final DiscountCampaignService service;

    @GetMapping("/active-web")
    public Mono<Map<String, Object>> getActiveWebDiscount() {
        return service.getBestActiveAutoWebDiscount()
                .map(d -> Map.<String, Object>of(
                        "active", true,
                        "id", d.id(),
                        "name", d.name(),
                        "kind", d.kind(),
                        "percent", d.percent(),
                        "startsAt", d.startsAt() != null ? d.startsAt().toString() : "",
                        "endsAt", d.endsAt() != null ? d.endsAt().toString() : "",
                        "terms", d.terms() != null ? d.terms() : ""
                ))
                .defaultIfEmpty(Map.of("active", false));
    }

    @PostMapping("/validate-coupon")
    public Mono<DiscountCampaignService.CouponValidationResult> validateCoupon(
            @RequestBody ValidateCouponRequest request) {
        return service.validateCoupon(
                request != null ? request.code() : null,
                request != null ? request.subtotal() : BigDecimal.ZERO
        );
    }

    public record ValidateCouponRequest(String code, BigDecimal subtotal) {}
}
