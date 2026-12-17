package com.example.dto.manager.response.order;

import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.util.List;

@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
public class ManagerOrderStockCheckResponse {

    private boolean allAvailable;
    private List<ItemStockStatus> items;

    @Getter
    @Setter
    @NoArgsConstructor
    @AllArgsConstructor
    public static class ItemStockStatus {
        private Long variantId;
        private String productName;
        private String toneName;
        private int requestedQuantity;
        private int availableStock;
        private int missingQuantity;
        private boolean available;
    }
}
