package com.example.service.manager.order;

import com.example.dto.manager.response.order.ManagerOrderHistoryEventResponse;
import org.springframework.r2dbc.core.DatabaseClient;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Flux;

import java.time.LocalDateTime;

@Service
public class ManagerOrderHistoryService {
    private final DatabaseClient database;

    public ManagerOrderHistoryService(DatabaseClient database) {
        this.database = database;
    }

    public Flux<ManagerOrderHistoryEventResponse> getHistory(Long orderId) {
        return database.sql("""
                SELECT
                    e.id,
                    e.order_id,
                    e.event_type,
                    e.order_item_id,
                    p.id AS product_id,
                    p.name AS product_name,
                    pv.tone_name AS tone_name,
                    e.event_at,
                    e.details::text AS details
                FROM order_history_event e
                LEFT JOIN order_item oi ON oi.id = e.order_item_id
                LEFT JOIN product_variant pv ON pv.id = COALESCE(
                    oi.product_variant_id,
                    CASE
                        WHEN (e.details->>'product_variant_id') ~ '^[0-9]+$'
                        THEN (e.details->>'product_variant_id')::bigint
                        ELSE NULL
                    END
                )
                LEFT JOIN product p ON p.id = pv.product_id
                WHERE e.order_id = :orderId
                ORDER BY e.event_at DESC, e.id DESC
                """)
                .bind("orderId", orderId)
                .map((row, metadata) -> new ManagerOrderHistoryEventResponse(
                        row.get("id", Long.class),
                        row.get("order_id", Long.class),
                        row.get("event_type", String.class),
                        row.get("order_item_id", Long.class),
                        row.get("product_id", Long.class),
                        row.get("product_name", String.class),
                        row.get("tone_name", String.class),
                        row.get("event_at", LocalDateTime.class),
                        row.get("details", String.class)))
                .all();
    }
}
