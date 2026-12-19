package com.example.dto.manager.request.variant;

import lombok.Getter;
import lombok.Setter;

@Getter
@Setter
public class ManagerStockFoundRequest {
    private Long variantId;
    private Integer quantity;
    private String notes;
}
