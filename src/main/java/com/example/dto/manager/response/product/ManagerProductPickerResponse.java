package com.example.dto.manager.response.product;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.util.List;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ManagerProductPickerResponse {
    private Long id;
    private String name;
    private String brandName;
    private String mainImageUrl;
    private List<VariantOption> variants;

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class VariantOption {
        private Long id;
        private Long productId;
        private String toneName;
        private String toneCode;
        private BigDecimal price;
        private Integer stock;
        private Integer position;
        private Boolean active;
    }
}
