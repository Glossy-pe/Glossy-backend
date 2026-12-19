package com.example.dto.manager.request.variant;

import lombok.Getter;
import lombok.Setter;

@Getter
@Setter
public class ManagerStockRemovalRequest {
    private Long variantId;
    private Integer quantity;
    private String reason;
    private String notes;
}
