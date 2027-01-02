package com.example.dto.manager.response.order;

import com.example.dto.manager.response.order_status.ManagerOrderStatusResponse;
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
public class ManagerOrderSummaryResponse {
    private Long id;
    private String orderCode;
    private Long customerId;
    private String customerName;
    private String customerAlias;
    private String customerAddress;
    private String size;
    private String dni;
    private String shipper;
    private String description;
    private Long orderStatusId;
    private ManagerOrderStatusResponse orderStatus;
    private LocalDateTime createdAt;
    private LocalDateTime scheduledSendAt;
    private BigDecimal total;
    private Integer totalQuantity;
    private Integer packedQuantity;
    private BigDecimal paidAmount;
}
