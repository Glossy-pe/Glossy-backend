package com.example.dto.guest.response.order;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.time.LocalDateTime;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class GuestQuoteOrderResponse {
    private Long id;
    private String orderCode;
    private String publicToken;
    private BigDecimal total;
    private LocalDateTime expiresAt;
}
