package com.example.service.manager.order;

import com.example.dto.manager.response.order.ManagerOrderHistoryEventResponse;
import org.springframework.r2dbc.core.DatabaseClient;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Flux;

@Service
public class ManagerOrderHistoryService {
    private final DatabaseClient database;

    public ManagerOrderHistoryService(DatabaseClient database) {
        this.database = database;
    }

    public Flux<ManagerOrderHistoryEventResponse> getHistory(Long orderId) {
        return database.sql("""
                SELECT id, order_id, event_type, order_item_id, event_at, details::text AS details
                FROM order_history_event
                WHERE order_id = :orderId
                ORDER BY event_at DESC, id DESC
                """)
                .bind("orderId", orderId)
                .map((row, metadata) -> new ManagerOrderHistoryEventResponse(
                        row.get("id", Long.class),
                        row.get("order_id", Long.class),
                        row.get("event_type", String.class),
                        row.get("order_item_id", Long.class),
                        row.get("event_at", java.time.LocalDateTime.class),
                        row.get("details", String.class)))
                .all();
    }
}
