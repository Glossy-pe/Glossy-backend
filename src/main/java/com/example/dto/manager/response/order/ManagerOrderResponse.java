package com.example.dto.manager.response.order;

import com.example.dto.manager.response.auditable.AuditableResponse;
import com.example.dto.manager.response.order_status.ManagerOrderStatusResponse;
import lombok.Getter;
import lombok.Setter;

import java.math.BigDecimal;
import java.time.LocalDateTime;

@Setter
@Getter
public class ManagerOrderResponse extends AuditableResponse {
    private Long id;

    private Long customerId;

    private String customerName;

    private String customerAlias;

    private String customerAddress;

    private String size;
    private String dni;
    private String shipper;

    private String description;

    private String orderCode;

    private Long orderStatusId;

    private ManagerOrderStatusResponse orderStatus;

    private BigDecimal costTotal;

    private BigDecimal total;

    private String publicToken;

    private LocalDateTime expiresAt;
    private LocalDateTime scheduledSendAt;
}
