package com.example.exception;

import com.example.dto.manager.response.order.ManagerOrderStockCheckResponse;
import lombok.Getter;

import java.util.List;

@Getter
public class InsufficientStockException extends RuntimeException {

    private final List<ManagerOrderStockCheckResponse.ItemStockStatus> items;

    public InsufficientStockException(String message, List<ManagerOrderStockCheckResponse.ItemStockStatus> items) {
        super(message);
        this.items = items;
    }
}
