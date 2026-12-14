package com.example.dto.manager.request.order;

import lombok.Getter;
import lombok.Setter;

import java.math.BigDecimal;
import java.time.LocalDateTime;

@Setter
@Getter
public class ManagerOrderRequest {

    private String customerName;

    private String customerAddress;

    private String size;
    private String dni;
    private String shipper;

    private String description;

    private LocalDateTime expiresAt;
    private LocalDateTime scheduledSendAt;

//    private String orderCode;

    private Long orderStatusId;

//    private BigDecimal costTotal;

//    private BigDecimal total;
}
