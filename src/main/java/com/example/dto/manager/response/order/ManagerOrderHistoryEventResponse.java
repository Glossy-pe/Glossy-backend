package com.example.dto.manager.response.order;

import java.time.LocalDateTime;

public record ManagerOrderHistoryEventResponse(
        Long id,
        Long orderId,
        String eventType,
        Long orderItemId,
        Long productId,
        String productName,
        String toneName,
        LocalDateTime occurredAt,
        String details) {}
