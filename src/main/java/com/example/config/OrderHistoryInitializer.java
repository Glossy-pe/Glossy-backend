package com.example.config;

import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.r2dbc.core.DatabaseClient;
import org.springframework.stereotype.Component;

@Component
public class OrderHistoryInitializer implements ApplicationRunner {
    private final DatabaseClient database;

    public OrderHistoryInitializer(DatabaseClient database) {
        this.database = database;
    }

    @Override
    public void run(ApplicationArguments args) {
        database.sql("""
                CREATE TABLE IF NOT EXISTS order_history_event (
                    id BIGSERIAL PRIMARY KEY,
                    order_id BIGINT NOT NULL,
                    event_type VARCHAR(40) NOT NULL,
                    order_item_id BIGINT NULL,
                    event_at TIMESTAMP NOT NULL DEFAULT NOW(),
                    details JSONB NULL
                )
                """).then()
                .then(database.sql("CREATE INDEX IF NOT EXISTS ix_order_history_order_date ON order_history_event(order_id, event_at DESC, id DESC)").then())
                .then(database.sql("""
                    CREATE OR REPLACE FUNCTION glossy_capture_order_history() RETURNS trigger AS $$
                    DECLARE target_order_id BIGINT;
                            target_item_id BIGINT;
                            event_name VARCHAR(40);
                            event_details JSONB;
                    BEGIN
                        IF TG_TABLE_NAME = 'orders' THEN
                            target_order_id := CASE WHEN TG_OP = 'DELETE' THEN OLD.id ELSE NEW.id END;
                            target_item_id := NULL;
                            IF TG_OP = 'INSERT' THEN
                                event_name := 'ORDER_CREATED';
                                event_details := jsonb_build_object('statusId', NEW.order_status_id, 'total', NEW.total);
                            ELSIF TG_OP = 'DELETE' THEN
                                event_name := 'ORDER_DELETED';
                                event_details := jsonb_build_object('orderCode', OLD.order_code, 'statusId', OLD.order_status_id, 'total', OLD.total);
                            ELSIF OLD.order_status_id IS DISTINCT FROM NEW.order_status_id THEN
                                event_name := 'STATUS_CHANGED';
                                event_details := jsonb_build_object('from', OLD.order_status_id, 'to', NEW.order_status_id);
                            ELSE
                                event_name := 'ORDER_UPDATED';
                                event_details := jsonb_build_object('before', jsonb_build_object('customerName', OLD.customer_name, 'address', OLD.customer_address, 'total', OLD.total),
                                                                    'after', jsonb_build_object('customerName', NEW.customer_name, 'address', NEW.customer_address, 'total', NEW.total));
                            END IF;
                        ELSE
                            target_order_id := CASE WHEN TG_OP = 'DELETE' THEN OLD.order_id ELSE NEW.order_id END;
                            target_item_id := CASE WHEN TG_OP = 'DELETE' THEN OLD.id ELSE NEW.id END;
                            IF TG_OP = 'INSERT' THEN
                                event_name := 'ITEM_ADDED';
                                event_details := jsonb_build_object('variantId', NEW.product_variant_id, 'quantity', NEW.quantity, 'unitPrice', NEW.unit_price);
                            ELSIF TG_OP = 'DELETE' THEN
                                event_name := 'ITEM_REMOVED';
                                event_details := jsonb_build_object('variantId', OLD.product_variant_id, 'quantity', OLD.quantity, 'unitPrice', OLD.unit_price);
                            ELSIF OLD.amount_paid IS DISTINCT FROM NEW.amount_paid OR OLD.is_paid IS DISTINCT FROM NEW.is_paid THEN
                                event_name := 'PAYMENT_UPDATED';
                                event_details := jsonb_build_object('from', OLD.amount_paid, 'to', NEW.amount_paid, 'isPaid', NEW.is_paid);
                            ELSIF OLD.is_packed IS DISTINCT FROM NEW.is_packed THEN
                                event_name := 'PACKING_UPDATED';
                                event_details := jsonb_build_object('from', OLD.is_packed, 'to', NEW.is_packed);
                            ELSE
                                event_name := 'ITEM_UPDATED';
                                event_details := jsonb_build_object('before', jsonb_build_object('variantId', OLD.product_variant_id, 'quantity', OLD.quantity, 'unitPrice', OLD.unit_price),
                                                                    'after', jsonb_build_object('variantId', NEW.product_variant_id, 'quantity', NEW.quantity, 'unitPrice', NEW.unit_price));
                            END IF;
                        END IF;
                        INSERT INTO order_history_event(order_id, event_type, order_item_id, event_at, details)
                        VALUES (target_order_id, event_name, target_item_id, NOW(), event_details);
                        IF TG_OP = 'DELETE' THEN RETURN OLD; ELSE RETURN NEW; END IF;
                    END;
                    $$ LANGUAGE plpgsql
                    """).then())
                .then(database.sql("DROP TRIGGER IF EXISTS trg_order_history_order ON orders").then())
                .then(database.sql("CREATE TRIGGER trg_order_history_order AFTER INSERT OR UPDATE OR DELETE ON orders FOR EACH ROW EXECUTE FUNCTION glossy_capture_order_history()").then())
                .then(database.sql("DROP TRIGGER IF EXISTS trg_order_history_item ON order_item").then())
                .then(database.sql("CREATE TRIGGER trg_order_history_item AFTER INSERT OR UPDATE OR DELETE ON order_item FOR EACH ROW EXECUTE FUNCTION glossy_capture_order_history()").then())
                .then(database.sql("""
                    INSERT INTO order_history_event(order_id, event_type, event_at, details)
                    SELECT o.id, 'ORDER_CREATED', COALESCE(o.created_at, NOW()),
                           jsonb_build_object('statusId', o.order_status_id, 'total', o.total)
                    FROM orders o
                    WHERE NOT EXISTS (
                        SELECT 1 FROM order_history_event history
                        WHERE history.order_id = o.id AND history.event_type = 'ORDER_CREATED'
                    )
                    """).then())
                .block();
    }
}
