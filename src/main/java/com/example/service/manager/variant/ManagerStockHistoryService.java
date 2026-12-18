package com.example.service.manager.variant;

import com.example.dto.manager.response.variant.ManagerStockHistoryResponse;
import com.example.entity.ProductVariant;
import com.example.repository.BoxPresentationRepository;
import com.example.repository.VariantRepository;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.r2dbc.core.DatabaseClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

@Service
public class ManagerStockHistoryService {
    private final DatabaseClient database;
    private final VariantRepository variantRepository;
    private final BoxPresentationRepository presentationRepository;

    public ManagerStockHistoryService(
            DatabaseClient database,
            VariantRepository variantRepository,
            BoxPresentationRepository presentationRepository) {
        this.database = database;
        this.variantRepository = variantRepository;
        this.presentationRepository = presentationRepository;
    }

    @Transactional
    public Mono<Void> initializeSchemaAndOpeningBalances() {
        return execute("""
                CREATE TABLE IF NOT EXISTS variant_stock_batch (
                    id BIGSERIAL PRIMARY KEY,
                    product_id BIGINT NOT NULL REFERENCES product(id),
                    purchase_id BIGINT NULL REFERENCES purchase(id) ON DELETE SET NULL,
                    batch_type VARCHAR(30) NOT NULL,
                    box_mode VARCHAR(30) NULL,
                    received_at TIMESTAMP NULL,
                    notes TEXT NULL,
                    created_at TIMESTAMP NOT NULL DEFAULT NOW()
                )
                """)
                .then(execute("CREATE UNIQUE INDEX IF NOT EXISTS ux_stock_batch_purchase ON variant_stock_batch(purchase_id) WHERE purchase_id IS NOT NULL"))
                .then(execute("CREATE UNIQUE INDEX IF NOT EXISTS ux_stock_batch_opening ON variant_stock_batch(product_id) WHERE batch_type = 'OPENING'"))
                .then(execute("CREATE INDEX IF NOT EXISTS ix_stock_batch_product_date ON variant_stock_batch(product_id, received_at, id)"))
                .then(execute("""
                        CREATE TABLE IF NOT EXISTS variant_stock_unit (
                            id BIGSERIAL PRIMARY KEY,
                            batch_id BIGINT NOT NULL REFERENCES variant_stock_batch(id) ON DELETE CASCADE,
                            variant_id BIGINT NOT NULL REFERENCES product_variant(id),
                            unit_number INTEGER NOT NULL,
                            order_item_id BIGINT NULL REFERENCES order_item(id) ON DELETE SET NULL,
                            manually_removed BOOLEAN NOT NULL DEFAULT FALSE,
                            manual_note TEXT NULL,
                            created_at TIMESTAMP NOT NULL DEFAULT NOW(),
                            UNIQUE(batch_id, variant_id, unit_number)
                        )
                        """))
                .then(execute("CREATE INDEX IF NOT EXISTS ix_stock_unit_variant_state ON variant_stock_unit(variant_id, order_item_id, manually_removed)"))
                .then(execute("ALTER TABLE box_presentation ADD COLUMN IF NOT EXISTS box_mode VARCHAR(30) NOT NULL DEFAULT 'MIXED_TONES'"))
                .then(execute("ALTER TABLE variant_stock_batch ADD COLUMN IF NOT EXISTS box_mode VARCHAR(30) NULL"))
                .then(execute("""
                        INSERT INTO variant_stock_batch(product_id, batch_type, received_at, notes)
                        SELECT DISTINCT pv.product_id, 'OPENING', CAST(NULL AS TIMESTAMP),
                               'Saldo anterior; no hay fecha ni movimientos históricos disponibles'
                        FROM product_variant pv
                        WHERE pv.stock > 0
                          AND NOT EXISTS (
                              SELECT 1 FROM variant_stock_batch b WHERE b.product_id = pv.product_id
                          )
                        ON CONFLICT DO NOTHING
                        """))
                .then(execute("""
                        INSERT INTO variant_stock_unit(batch_id, variant_id, unit_number)
                        SELECT b.id, pv.id, series.unit_number
                        FROM variant_stock_batch b
                        JOIN product_variant pv ON pv.product_id = b.product_id
                        CROSS JOIN LATERAL generate_series(1, pv.stock) AS series(unit_number)
                        WHERE b.batch_type = 'OPENING'
                        ON CONFLICT(batch_id, variant_id, unit_number) DO NOTHING
                        """));
    }

    @Transactional
    public Mono<Void> receive(Long productId, Long purchaseId, String type, LocalDateTime receivedAt,
                              String notes, Map<Long, Integer> quantities) {
        return receive(productId, purchaseId, type, null, receivedAt, notes, quantities);
    }

    @Transactional
    public Mono<Void> receive(Long productId, Long purchaseId, String type, String boxMode,
                              LocalDateTime receivedAt, String notes, Map<Long, Integer> quantities) {
        if (quantities == null || quantities.isEmpty()) return Mono.empty();
        DatabaseClient.GenericExecuteSpec insert = database.sql("""
                INSERT INTO variant_stock_batch(product_id, purchase_id, batch_type, box_mode, received_at, notes)
                VALUES (:productId, :purchaseId, :type, :boxMode, :receivedAt, :notes)
                RETURNING id
                """).bind("productId", productId).bind("type", type);
        insert = nullable(insert, "purchaseId", purchaseId, Long.class);
        insert = nullable(insert, "boxMode", boxMode, String.class);
        insert = nullable(insert, "receivedAt", receivedAt, LocalDateTime.class);
        insert = nullable(insert, "notes", notes, String.class);
        return insert.map((row, metadata) -> row.get("id", Long.class)).one()
                .flatMap(batchId -> Flux.fromIterable(quantities.entrySet())
                        .filter(entry -> entry.getValue() != null && entry.getValue() > 0)
                        .concatMap(entry -> database.sql("""
                                INSERT INTO variant_stock_unit(batch_id, variant_id, unit_number)
                                SELECT :batchId, :variantId, units.unit_number
                                FROM generate_series(1, :quantity) AS units(unit_number)
                                """)
                                .bind("batchId", batchId)
                                .bind("variantId", entry.getKey())
                                .bind("quantity", entry.getValue())
                                .fetch().rowsUpdated())
                        .then());
    }

    @Transactional
    public Mono<Void> allocateToOrder(Long variantId, int quantity, Long orderItemId) {
        if (quantity <= 0) return Mono.empty();
        return database.sql("""
                WITH chosen AS (
                    SELECT u.id
                    FROM variant_stock_unit u
                    JOIN variant_stock_batch b ON b.id = u.batch_id
                    WHERE u.variant_id = :variantId
                      AND u.order_item_id IS NULL
                      AND NOT u.manually_removed
                    ORDER BY b.received_at ASC NULLS FIRST, b.id ASC, u.id ASC
                    LIMIT :quantity
                    FOR UPDATE OF u SKIP LOCKED
                )
                UPDATE variant_stock_unit u
                SET order_item_id = :orderItemId
                FROM chosen
                WHERE u.id = chosen.id
                """)
                .bind("variantId", variantId)
                .bind("quantity", quantity)
                .bind("orderItemId", orderItemId)
                .fetch().rowsUpdated()
                .flatMap(updated -> updated == quantity
                        ? Mono.empty()
                        : Mono.error(new IllegalStateException("No hay unidades históricas libres para la variante " + variantId)));
    }

    @Transactional
    public Mono<Void> reconcileAvailableStock(Long variantId, int expectedStock) {
        return database.sql("""
                SELECT COUNT(*) AS available
                FROM variant_stock_unit
                WHERE variant_id = :variantId AND order_item_id IS NULL AND NOT manually_removed
                """)
                .bind("variantId", variantId)
                .map((row, metadata) -> row.get("available", Long.class).intValue())
                .one()
                .flatMap(available -> {
                    int delta = expectedStock - available;
                    if (delta == 0) return Mono.empty();
                    if (delta > 0) {
                        return variantRepository.findById(variantId)
                                .switchIfEmpty(Mono.error(new IllegalArgumentException("Variant not found: " + variantId)))
                                .flatMap(variant -> receive(variant.getProductId(), null, "RECONCILIATION", LocalDateTime.now(),
                                        "Unidades inicializadas para coincidir con el stock actual", Map.of(variantId, delta)));
                    }
                    return markManualRemoval(variantId, -delta, "Ajuste automático para coincidir con el stock actual");
                });
    }

    @Transactional
    public Mono<Integer> releaseFromOrder(Long orderItemId, Long variantId, int quantity) {
        if (quantity <= 0) return Mono.just(0);
        return database.sql("""
                WITH chosen AS (
                    SELECT id FROM variant_stock_unit
                    WHERE order_item_id = :orderItemId AND variant_id = :variantId
                    ORDER BY id DESC
                    LIMIT :quantity
                    FOR UPDATE
                )
                UPDATE variant_stock_unit u
                SET order_item_id = NULL
                FROM chosen
                WHERE u.id = chosen.id
                """)
                .bind("orderItemId", orderItemId)
                .bind("variantId", variantId)
                .bind("quantity", quantity)
                .fetch().rowsUpdated()
                .map(Long::intValue);
    }

    @Transactional
    public Mono<Void> markManualRemoval(Long variantId, int quantity, String note) {
        if (quantity <= 0) return Mono.empty();
        return database.sql("""
                WITH chosen AS (
                    SELECT u.id FROM variant_stock_unit u
                    JOIN variant_stock_batch b ON b.id = u.batch_id
                    WHERE u.variant_id = :variantId AND u.order_item_id IS NULL AND NOT u.manually_removed
                    ORDER BY b.received_at ASC NULLS FIRST, b.id ASC, u.id ASC
                    LIMIT :quantity
                    FOR UPDATE OF u SKIP LOCKED
                )
                UPDATE variant_stock_unit u
                SET manually_removed = TRUE, manual_note = :note
                FROM chosen
                WHERE u.id = chosen.id
                """)
                .bind("variantId", variantId)
                .bind("quantity", quantity)
                .bind("note", note)
                .fetch().rowsUpdated()
                .flatMap(updated -> updated == quantity
                        ? Mono.empty()
                        : Mono.error(new IllegalStateException("No hay suficientes unidades disponibles para el ajuste manual")));
    }

    public Mono<ManagerStockHistoryResponse> getProductHistory(Long productId) {
        return Mono.zip(
                variantRepository.findByProductId(productId).sort((a, b) -> {
                    int position = Integer.compare(a.getPosition() == null ? Integer.MAX_VALUE : a.getPosition(),
                            b.getPosition() == null ? Integer.MAX_VALUE : b.getPosition());
                    return position != 0 ? position : Long.compare(a.getId(), b.getId());
                }).collectList(),
                presentationRepository.findByProductId(productId).map(Mono::just).defaultIfEmpty(Mono.empty())
        ).flatMap(tuple -> {
            List<ProductVariant> variants = tuple.getT1();
            ManagerStockHistoryResponse response = new ManagerStockHistoryResponse();
            response.setProductId(productId);
            response.setVariants(variants.stream().map(variant -> {
                var row = new ManagerStockHistoryResponse.Variant();
                row.setId(variant.getId());
                row.setToneName(variant.getToneName());
                row.setToneCode(variant.getToneCode());
                row.setStock(variant.getStock());
                return row;
            }).toList());
            return tuple.getT2().flatMap(presentation -> {
                response.setBoxMode(presentation.getBoxMode());
                response.setBoxUnits(presentation.getTotalUnits());
                return loadBatches(productId, response);
            }).switchIfEmpty(loadBatches(productId, response));
        });
    }

    private Mono<ManagerStockHistoryResponse> loadBatches(Long productId, ManagerStockHistoryResponse response) {
        Map<Long, ManagerStockHistoryResponse.Batch> batches = new LinkedHashMap<>();
        return database.sql("""
                SELECT b.id AS batch_id, b.batch_type, b.box_mode, b.received_at, b.notes,
                       u.id AS unit_id, u.variant_id, pv.tone_name, pv.tone_code, u.unit_number,
                       CASE WHEN u.order_item_id IS NOT NULL THEN 'ORDER'
                            WHEN u.manually_removed THEN 'MANUAL'
                            ELSE 'AVAILABLE' END AS unit_state,
                       u.order_item_id, u.manual_note, oi.order_id, o.order_code, o.customer_name, o.created_at AS order_date
                FROM variant_stock_batch b
                LEFT JOIN variant_stock_unit u ON u.batch_id = b.id
                LEFT JOIN product_variant pv ON pv.id = u.variant_id
                LEFT JOIN order_item oi ON oi.id = u.order_item_id
                LEFT JOIN orders o ON o.id = oi.order_id
                WHERE b.product_id = :productId
                ORDER BY b.received_at ASC NULLS FIRST, b.id ASC, u.variant_id ASC, u.unit_number ASC
                """)
                .bind("productId", productId)
                .map((row, metadata) -> {
                    Long batchId = row.get("batch_id", Long.class);
                    var batch = batches.computeIfAbsent(batchId, id -> {
                        var value = new ManagerStockHistoryResponse.Batch();
                        value.setId(id);
                        value.setType(row.get("batch_type", String.class));
                        value.setBoxMode(row.get("box_mode", String.class));
                        value.setReceivedAt(row.get("received_at", LocalDateTime.class));
                        value.setNotes(row.get("notes", String.class));
                        return value;
                    });
                    Long unitId = row.get("unit_id", Long.class);
                    if (unitId != null) {
                        var unit = new ManagerStockHistoryResponse.Unit();
                        unit.setId(unitId);
                        unit.setVariantId(row.get("variant_id", Long.class));
                        unit.setToneName(row.get("tone_name", String.class));
                        unit.setToneCode(row.get("tone_code", String.class));
                        unit.setUnitNumber(row.get("unit_number", Integer.class));
                        unit.setState(row.get("unit_state", String.class));
                        unit.setManualNote(row.get("manual_note", String.class));
                        unit.setOrderItemId(row.get("order_item_id", Long.class));
                        unit.setOrderId(row.get("order_id", Long.class));
                        unit.setOrderCode(row.get("order_code", String.class));
                        unit.setCustomerName(row.get("customer_name", String.class));
                        unit.setOrderDate(row.get("order_date", LocalDateTime.class));
                        batch.getUnits().add(unit);
                    }
                    return batchId;
                })
                .all().then(Mono.fromSupplier(() -> {
                    response.setBatches(new ArrayList<>(batches.values()));
                    return response;
                }));
    }

    private Mono<Void> execute(String sql) {
        return database.sql(sql).fetch().rowsUpdated().then();
    }

    private DatabaseClient.GenericExecuteSpec nullable(DatabaseClient.GenericExecuteSpec spec,
            String name, Object value, Class<?> type) {
        return value == null ? spec.bindNull(name, type) : spec.bind(name, value);
    }
}
