package com.example.dto.guest.request.order;

import lombok.Data;

import java.util.List;

@Data
public class GuestQuoteOrderRequest {
    private List<Item> items;
    private String couponCode;

    @Data
    public static class Item {
        private Long productVariantId;
        private Integer quantity;
        private Long saleTemplateId;
    }
}
