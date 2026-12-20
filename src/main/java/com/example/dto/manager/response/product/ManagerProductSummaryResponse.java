package com.example.dto.manager.response.product;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ManagerProductSummaryResponse {
    private Long id;
    private String name;
    private String description;
    private String label;
    private Boolean active;
    private Long categoryId;
    private String mainImageUrl;
    private BigDecimal minPrice;
    private Integer totalStock;
    private Integer variantCount;
}
