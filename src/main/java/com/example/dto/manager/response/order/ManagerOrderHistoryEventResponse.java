package com.example.dto.manager.response.order;

import java.time.LocalDateTime;

public record ManagerOrderHistoryEventResponse(
        Long id,
        Long orderId,
        String eventType,
        Long orderItemId,
        LocalDateTime occurredAt,
        String details) {}
