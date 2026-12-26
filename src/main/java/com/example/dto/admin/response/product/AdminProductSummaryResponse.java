package com.example.dto.admin.response.product;

import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.math.BigDecimal;
import java.time.LocalDateTime;

@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
public class AdminProductSummaryResponse {
    private Long id;
    private String name;
    private String description;
    private String label;
    private Boolean active;
    private Boolean deleted;
    private LocalDateTime deletedAt;
    private Long categoryId;
    private String categoryName;
    private String mainImageUrl;
    private BigDecimal minPrice;
    private Integer totalStock;
    private Integer variantCount;
}
