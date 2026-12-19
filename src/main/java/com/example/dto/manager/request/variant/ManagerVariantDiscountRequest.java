package com.example.dto.manager.request.variant;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import lombok.Getter;
import lombok.Setter;

@Getter @Setter
public class ManagerVariantDiscountRequest {
    private BigDecimal discountPercent;
    private LocalDateTime discountStartAt;
    private LocalDateTime discountEndAt;
}
