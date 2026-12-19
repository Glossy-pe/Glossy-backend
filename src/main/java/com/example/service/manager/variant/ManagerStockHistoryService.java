package com.example.service.manager.variant;

import com.example.dto.manager.response.variant.ManagerStockHistoryResponse;
import com.example.entity.ProductVariant;
import com.example.repository.BoxPresentationRepository;
import com.example.repository.VariantRepository;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import org.springframework.http.HttpStatus;
import org.springframework.r2dbc.core.DatabaseClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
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
                .then(execute("""
                        CREATE TABLE IF NOT EXISTS variant_stock_unit_event (
                            id BIGSERIAL PRIMARY KEY,
                            unit_id BIGINT NOT NULL REFERENCES variant_stock_unit(id) ON DELETE CASCADE,
                            event_type VARCHAR(30) NOT NULL,
                            event_at TIMESTAMP NULL,
                            order_id BIGINT NULL,
                            order_code VARCHAR(100) NULL,
                            customer_name TEXT NULL,
                            note TEXT NULL,
                            created_at TIMESTAMP NOT NULL DEFAULT NOW()
                        )
                        """))
                .then(execute("CREATE INDEX IF NOT EXISTS ix_stock_unit_event_unit_date ON variant_stock_unit_event(unit_id, event_at, id)"))
                .then(execute("ALTER TABLE box_presentation ADD COLUMN IF NOT EXISTS box_mode VARCHAR(30) NOT NULL DEFAULT 'MIXED_TONES'"))
                .then(execute("ALTER TABLE box_presentation ADD COLUMN IF NOT EXISTS cost_per_box NUMERIC(12,4) NULL"))
                .then(execute("ALTER TABLE product_variant ADD COLUMN IF NOT EXISTS discount_percent NUMERIC(5,2) NOT NULL DEFAULT 0"))
                .then(execute("ALTER TABLE product_variant ADD COLUMN IF NOT EXISTS discount_start_at TIMESTAMP NULL"))
                .then(execute("ALTER TABLE product_variant ADD COLUMN IF NOT EXISTS discount_end_at TIMESTAMP NULL"))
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
                        """))
                .then(normalizeLegacyBatches())
                .then(consolidateUntrackedReturnBatches());
    }

    private Mono<Void> normalizeLegacyBatches() {
        return normalizeLegacyBatches(null);
    }

    private Mono<Void> normalizeLegacyBatches(Long productId) {
        String productFilter = productId == null ? "" : "AND b.product_id = :productId";
        DatabaseClient.GenericExecuteSpec query = database.sql("""
                SELECT b.id AS batch_id, b.product_id, b.purchase_id, b.batch_type, COALESCE(b.received_at, b.created_at) AS received_at, b.notes,
                       COALESCE(bp.box_mode, b.box_mode, last_box.box_mode, 'MIXED_TONES') AS box_mode,
                       COALESCE(bp.total_units, last_box.box_units) AS box_units,
                       (SELECT COUNT(*) FROM product_variant configured_variant
                        WHERE configured_variant.product_id = b.product_id
                          AND COALESCE(configured_variant.deleted, FALSE) = FALSE) AS active_variants,
                       u.id AS unit_id, u.variant_id
                FROM variant_stock_batch b
                LEFT JOIN box_presentation bp ON bp.product_id = b.product_id
                LEFT JOIN LATERAL (
                    SELECT p.box_units, stock_batch.box_mode
                    FROM purchase p
                    LEFT JOIN variant_stock_batch stock_batch ON stock_batch.purchase_id = p.id
                    WHERE p.product_id = b.product_id AND p.type = 'BOX' AND p.box_units IS NOT NULL
                    ORDER BY p.purchase_date DESC, p.id DESC
                    LIMIT 1
                ) last_box ON TRUE
                JOIN variant_stock_unit u ON u.batch_id = b.id
                WHERE (
                    b.batch_type = 'OPENING'
                    OR (
                        b.batch_type <> 'OPENING'
                        AND EXISTS (
                            SELECT 1
                            FROM variant_stock_unit oversized_unit
                            WHERE oversized_unit.batch_id = b.id
                            GROUP BY oversized_unit.variant_id
                            HAVING COUNT(*) > CASE
                                WHEN COALESCE(bp.box_mode, b.box_mode, last_box.box_mode, 'MIXED_TONES') = 'SINGLE_TONE'
                                    THEN COALESCE(bp.total_units, last_box.box_units)
                                ELSE GREATEST(1, COALESCE(bp.total_units, last_box.box_units) /
                                    GREATEST((SELECT COUNT(*) FROM product_variant active_variant
                                        WHERE active_variant.product_id = b.product_id
                                          AND active_variant.active = TRUE
                                          AND COALESCE(active_variant.deleted, FALSE) = FALSE), 1))
                                END
                        )
                    )
                )
                  AND COALESCE(bp.total_units, last_box.box_units) > 0
                  %s
                ORDER BY b.id, u.variant_id, u.id
                """.formatted(productFilter));
        if (productId != null) query = query.bind("productId", productId);
        return query
                .map((row, metadata) -> new StockBatchUnit(
                        row.get("batch_id", Long.class),
                        row.get("product_id", Long.class),
                        row.get("purchase_id", Long.class),
                        row.get("variant_id", Long.class),
                        row.get("unit_id", Long.class),
                        row.get("box_mode", String.class),
                        row.get("box_units", Integer.class),
                        row.get("active_variants", Long.class).intValue(),
                        row.get("batch_type", String.class),
                        row.get("received_at", LocalDateTime.class),
                        row.get("notes", String.class)))
                .all()
                .collectList()
                .flatMap(batchUnits -> {
                    Map<Long, List<StockBatchUnit>> byBatch = new LinkedHashMap<>();
                    batchUnits.forEach(unit -> byBatch.computeIfAbsent(unit.batchId(), ignored -> new ArrayList<>()).add(unit));
                    return Flux.fromIterable(byBatch.values())
                            .concatMap(this::splitBatchToCapacity)
                            .then();
                });
    }

    private Mono<Void> splitBatchToCapacity(List<StockBatchUnit> units) {
        if (units.isEmpty()) return Mono.empty();
        StockBatchUnit first = units.get(0);
        boolean singleTone = "SINGLE_TONE".equals(first.boxMode());
        int boxUnits = first.boxUnits() == null || first.boxUnits() < 1 ? 1 : first.boxUnits();
        int activeVariants = Math.max(1, first.activeVariants());
        int capacityPerTone = singleTone ? boxUnits : Math.max(1, boxUnits / activeVariants);

        Map<Long, List<StockBatchUnit>> byVariant = new TreeMap<>();
        units.forEach(unit -> byVariant.computeIfAbsent(unit.variantId(), ignored -> new ArrayList<>()).add(unit));
        byVariant.values().forEach(variantUnits -> variantUnits.sort(Comparator.comparingLong(StockBatchUnit::unitId)));

        Map<BoxKey, List<UnitPlacement>> boxes = new TreeMap<>(Comparator
                .comparingInt(BoxKey::sequence)
                .thenComparing(key -> key.variantId() == null ? Long.MIN_VALUE : key.variantId()));
        byVariant.forEach((variantId, variantUnits) -> {
            for (int index = 0; index < variantUnits.size(); index++) {
                int sequence = index / capacityPerTone;
                int unitNumber = index % capacityPerTone + 1;
                BoxKey key = new BoxKey(singleTone ? variantId : null, sequence);
                boxes.computeIfAbsent(key, ignored -> new ArrayList<>())
                        .add(new UnitPlacement(variantUnits.get(index).unitId(), unitNumber));
            }
        });

        boolean openingBalance = "OPENING".equals(first.batchType());
        LocalDateTime receivedAt = openingBalance ? LocalDateTime.now().minusDays(1) : first.receivedAt();
        String note = openingBalance
                ? "Box reconstruido del saldo previo; fecha referencial de ingreso"
                : (first.notes() == null || first.notes().isBlank() ? "Ingreso registrado" : first.notes())
                        + " · dividido según capacidad configurada del BOX";
        String batchType = openingBalance ? "BOX" : first.batchType();
        return Flux.fromIterable(boxes.entrySet())
                .concatMap(entry -> createSplitBatch(first, entry.getKey(), entry.getValue(), receivedAt, note,
                        batchType, openingBalance))
                .then(database.sql("DELETE FROM variant_stock_batch WHERE id = :batchId")
                        .bind("batchId", first.batchId()).fetch().rowsUpdated().then());
    }

    private Mono<Void> createSplitBatch(StockBatchUnit sourceBatch, BoxKey key, List<UnitPlacement> placements,
                                           LocalDateTime receivedAt, String note, String batchType,
                                           boolean recordOpeningEvents) {
        DatabaseClient.GenericExecuteSpec insert = database.sql("""
                INSERT INTO variant_stock_batch(product_id, purchase_id, batch_type, box_mode, received_at, notes)
                VALUES (:productId, :purchaseId, :batchType, :boxMode, :receivedAt, :notes)
                RETURNING id
                """)
                .bind("productId", sourceBatch.productId())
                .bind("batchType", batchType)
                .bind("boxMode", sourceBatch.boxMode())
                .bind("receivedAt", receivedAt)
                .bind("notes", note + " · caja " + (key.sequence() + 1));
        insert = nullable(insert, "purchaseId", key.sequence() == 0 ? sourceBatch.purchaseId() : null, Long.class);
        return insert
                .map((row, metadata) -> row.get("id", Long.class))
                .one()
                .flatMap(boxId -> {
                    String values = java.util.stream.IntStream.range(0, placements.size())
                            .mapToObj(index -> "(:unitId" + index + ", :unitNumber" + index + ")")
                            .collect(java.util.stream.Collectors.joining(", "));
                    DatabaseClient.GenericExecuteSpec move = database.sql("""
                            UPDATE variant_stock_unit u
                            SET batch_id = :batchId, unit_number = placed.unit_number
                            FROM (VALUES %s) AS placed(id, unit_number)
                            WHERE u.id = placed.id
                            RETURNING u.id
                            """.formatted(values))
                            .bind("batchId", boxId);
                    for (int index = 0; index < placements.size(); index++) {
                        UnitPlacement placement = placements.get(index);
                        move = move.bind("unitId" + index, placement.unitId())
                                .bind("unitNumber" + index, placement.unitNumber());
                    }
                    return move.map((row, metadata) -> row.get("id", Long.class)).all().collectList()
                            .flatMap(movedIds -> {
                                if (movedIds.size() != placements.size())
                                    return Mono.error(new IllegalStateException("No se pudieron distribuir todas las unidades de la caja"));
                                if (!recordOpeningEvents) return Mono.empty();
                                String eventValues = java.util.stream.IntStream.range(0, movedIds.size())
                                        .mapToObj(index -> "(:eventUnit" + index + ", 'RECEIVED', :eventAt, :eventNote)")
                                        .collect(java.util.stream.Collectors.joining(", "));
                                DatabaseClient.GenericExecuteSpec events = database.sql("""
                                        INSERT INTO variant_stock_unit_event(unit_id, event_type, event_at, note)
                                        VALUES %s
                                        """.formatted(eventValues))
                                        .bind("eventAt", receivedAt)
                                        .bind("eventNote", note);
                                for (int index = 0; index < movedIds.size(); index++)
                                    events = events.bind("eventUnit" + index, movedIds.get(index));
                                return events.fetch().rowsUpdated().then();
                            });
                });
    }

    private record StockBatchUnit(Long batchId, Long productId, Long purchaseId, Long variantId, Long unitId,
                               String boxMode, Integer boxUnits, Integer activeVariants, String batchType,
                               LocalDateTime receivedAt, String notes) {}
    private record BoxKey(Long variantId, int sequence) {}
    private record UnitPlacement(Long unitId, int unitNumber) {}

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
        LocalDateTime eventAt = receivedAt == null ? LocalDateTime.now() : receivedAt;
        String eventNote = notes == null || notes.isBlank() ? "Unidad recibida" : notes;
        return insert.map((row, metadata) -> row.get("id", Long.class)).one()
                .flatMap(batchId -> Flux.fromIterable(quantities.entrySet())
                        .filter(entry -> entry.getValue() != null && entry.getValue() > 0)
                        .concatMap(entry -> database.sql("""
                                WITH inserted AS (
                                INSERT INTO variant_stock_unit(batch_id, variant_id, unit_number)
                                SELECT :batchId, :variantId, units.unit_number
                                FROM generate_series(1, :quantity) AS units(unit_number)
                                RETURNING id
                                )
                                INSERT INTO variant_stock_unit_event(unit_id, event_type, event_at, note)
                                SELECT id, 'RECEIVED', :eventAt, :eventNote FROM inserted
                                """)
                                .bind("batchId", batchId)
                                .bind("variantId", entry.getKey())
                                .bind("quantity", entry.getValue())
                                .bind("eventAt", eventAt)
                                .bind("eventNote", eventNote)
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
                    ORDER BY (
                        SELECT COUNT(*)
                        FROM variant_stock_unit box_unit
                        WHERE box_unit.batch_id = b.id
                          AND box_unit.order_item_id IS NULL
                          AND NOT box_unit.manually_removed
                    ) ASC,
                    b.received_at ASC NULLS FIRST, b.id ASC, u.id ASC
                    LIMIT :quantity
                    FOR UPDATE OF u SKIP LOCKED
                ), updated AS (
                UPDATE variant_stock_unit u
                SET order_item_id = :orderItemId
                FROM chosen
                WHERE u.id = chosen.id
                RETURNING u.id
                )
                INSERT INTO variant_stock_unit_event(unit_id, event_type, event_at, order_id, order_code, customer_name, note)
                SELECT updated.id, 'RESERVED', NOW(), oi.order_id, o.order_code, o.customer_name,
                       'Unidad reservada para una orden'
                FROM updated
                JOIN order_item oi ON oi.id = :orderItemId
                LEFT JOIN orders o ON o.id = oi.order_id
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
                ), released AS (
                UPDATE variant_stock_unit u
                SET order_item_id = NULL
                FROM chosen
                WHERE u.id = chosen.id
                RETURNING u.id
                )
                INSERT INTO variant_stock_unit_event(unit_id, event_type, event_at, order_id, order_code, customer_name, note)
                SELECT released.id, 'RETURNED', NOW(), oi.order_id, o.order_code, o.customer_name,
                       'Unidad devuelta al stock desde una orden'
                FROM released
                JOIN order_item oi ON oi.id = :orderItemId
                LEFT JOIN orders o ON o.id = oi.order_id
                """)
                .bind("orderItemId", orderItemId)
                .bind("variantId", variantId)
                .bind("quantity", quantity)
                .fetch().rowsUpdated()
                .map(Long::intValue);
    }

    @Transactional
    public Mono<Void> markManualRemoval(Long variantId, int quantity, String note) {
        return markManualRemoval(variantId, quantity, "LOST", note);
    }

    @Transactional
    public Mono<Void> markManualRemoval(Long variantId, int quantity, String eventType, String note) {
        if (quantity <= 0) return Mono.empty();
        return database.sql("""
                WITH chosen AS (
                    SELECT u.id FROM variant_stock_unit u
                    JOIN variant_stock_batch b ON b.id = u.batch_id
                    WHERE u.variant_id = :variantId AND u.order_item_id IS NULL AND NOT u.manually_removed
                    ORDER BY b.received_at ASC NULLS FIRST, b.id ASC, u.id ASC
                    LIMIT :quantity
                    FOR UPDATE OF u SKIP LOCKED
                ), removed AS (
                UPDATE variant_stock_unit u
                SET manually_removed = TRUE, manual_note = :note
                FROM chosen
                WHERE u.id = chosen.id
                RETURNING u.id
                )
                INSERT INTO variant_stock_unit_event(unit_id, event_type, event_at, note)
                SELECT id, :eventType, NOW(), :note FROM removed
                """)
                .bind("variantId", variantId)
                .bind("quantity", quantity)
                .bind("eventType", eventType)
                .bind("note", note)
                .fetch().rowsUpdated()
                .flatMap(updated -> updated == quantity
                        ? Mono.empty()
                        : Mono.error(new IllegalStateException("No hay suficientes unidades disponibles para el ajuste manual")));
    }

    @Transactional
    public Mono<Void> restoreFoundLostUnits(Long variantId, int quantity, String note) {
        if (quantity <= 0) return Mono.empty();
        return database.sql("""
                WITH chosen AS (
                    SELECT u.id
                    FROM variant_stock_unit u
                    WHERE u.variant_id = :variantId
                      AND u.manually_removed = TRUE
                      AND (
                          SELECT e.event_type
                          FROM variant_stock_unit_event e
                          WHERE e.unit_id = u.id
                          ORDER BY e.event_at DESC NULLS LAST, e.id DESC
                          LIMIT 1
                      ) = 'LOST'
                    ORDER BY u.id ASC
                    LIMIT :quantity
                    FOR UPDATE OF u SKIP LOCKED
                ), restored AS (
                    UPDATE variant_stock_unit u
                    SET manually_removed = FALSE, manual_note = NULL
                    FROM chosen
                    WHERE u.id = chosen.id
                    RETURNING u.id
                )
                INSERT INTO variant_stock_unit_event(unit_id, event_type, event_at, note)
                SELECT id, 'FOUND', NOW(), :note FROM restored
                """)
                .bind("variantId", variantId)
                .bind("quantity", quantity)
                .bind("note", note == null || note.isBlank() ? "Pieza perdida encontrada y devuelta al stock" : note.trim())
                .fetch().rowsUpdated()
                .flatMap(updated -> updated == quantity
                        ? Mono.empty()
                        : Mono.error(new IllegalStateException("No hay suficientes unidades perdidas para marcar como encontradas")));
    }

    @Transactional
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
                row.setActive(variant.getActive());
                row.setDeleted(variant.getDeleted());
                return row;
            }).toList());
            return tuple.getT2().flatMap(presentation -> {
                response.setBoxConfigurationStored(true);
                response.setBoxMode(presentation.getBoxMode());
                response.setBoxUnits(presentation.getTotalUnits());
                response.setCostPerBox(presentation.getCostPerBox());
                setUnitsPerVariant(response, variants, presentation.getBoxMode(), presentation.getTotalUnits());
                return Mono.just(response);
            })
                    .switchIfEmpty(inferBoxPresentation(productId, variants, response))
                    .flatMap(ignored -> normalizeLegacyBatches(productId).then(loadBatches(productId, response)));
        });
    }

    private Mono<ManagerStockHistoryResponse> inferBoxPresentation(Long productId, List<ProductVariant> variants,
                                                                   ManagerStockHistoryResponse response) {
        return database.sql("""
                SELECT purchase.box_units, purchase.total_cost AS cost_per_box,
                       COALESCE(stock_batch.box_mode, 'MIXED_TONES') AS box_mode
                FROM purchase
                LEFT JOIN variant_stock_batch stock_batch ON stock_batch.purchase_id = purchase.id
                WHERE purchase.product_id = :productId AND purchase.type = 'BOX' AND purchase.box_units IS NOT NULL
                ORDER BY purchase.purchase_date DESC, purchase.id DESC
                LIMIT 1
                """)
                .bind("productId", productId)
                .map((row, metadata) -> new InferredBox(row.get("box_units", Integer.class), row.get("box_mode", String.class), row.get("cost_per_box", java.math.BigDecimal.class)))
                .one()
                .map(inferred -> {
                    Integer boxUnits = inferred.units();
                    String mode = inferred.mode() == null ? "MIXED_TONES" : inferred.mode();
                    response.setBoxMode(mode);
                    response.setBoxUnits(boxUnits);
                    response.setCostPerBox(inferred.costPerBox());
                    setUnitsPerVariant(response, variants, mode, boxUnits);
                    return response;
                })
                .defaultIfEmpty(response);
    }

    private void setUnitsPerVariant(ManagerStockHistoryResponse response, List<ProductVariant> variants,
                                   String boxMode, Integer boxUnits) {
        if (boxUnits == null || boxUnits < 1) return;
        int activeVariants = (int) variants.stream()
                .filter(variant -> !Boolean.TRUE.equals(variant.getDeleted()))
                .count();
        if ("SINGLE_TONE".equals(boxMode)) {
            response.setUnitsPerVariant(boxUnits);
        } else if (activeVariants > 0 && boxUnits % activeVariants == 0) {
            response.setUnitsPerVariant(boxUnits / activeVariants);
        }
    }

    private record InferredBox(Integer units, String mode, java.math.BigDecimal costPerBox) {}

    private Mono<ManagerStockHistoryResponse> loadBatches(Long productId, ManagerStockHistoryResponse response) {
        Map<Long, ManagerStockHistoryResponse.Batch> batches = new LinkedHashMap<>();
        Map<Long, ManagerStockHistoryResponse.Unit> units = new LinkedHashMap<>();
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
                ORDER BY CASE WHEN (
                            SELECT COUNT(*) FROM variant_stock_unit available_unit
                            WHERE available_unit.batch_id = b.id
                              AND available_unit.order_item_id IS NULL
                              AND NOT available_unit.manually_removed
                         ) = 0 THEN 1 ELSE 0 END ASC,
                         (SELECT COUNT(*) FROM variant_stock_unit available_unit
                          WHERE available_unit.batch_id = b.id
                            AND available_unit.order_item_id IS NULL
                            AND NOT available_unit.manually_removed) ASC,
                         b.received_at ASC NULLS FIRST, b.id ASC, u.variant_id ASC, u.unit_number ASC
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
                        units.put(unitId, unit);
                    }
                    return batchId;
                })
                .all().then(Mono.defer(() -> {
                    response.setBatches(new ArrayList<>(batches.values()));
                    return database.sql("""
                            SELECT e.id, e.unit_id, e.event_type, e.event_at, e.order_id,
                                   e.order_code, e.customer_name, e.note
                            FROM variant_stock_unit_event e
                            JOIN variant_stock_unit u ON u.id = e.unit_id
                            JOIN variant_stock_batch b ON b.id = u.batch_id
                            WHERE b.product_id = :productId
                            ORDER BY e.event_at ASC NULLS FIRST, e.id ASC
                            """)
                            .bind("productId", productId)
                            .map((row, metadata) -> {
                                Long unitId = row.get("unit_id", Long.class);
                                ManagerStockHistoryResponse.Unit unit = units.get(unitId);
                                if (unit != null) {
                                    var event = new ManagerStockHistoryResponse.Event();
                                    event.setId(row.get("id", Long.class));
                                    event.setType(row.get("event_type", String.class));
                                    event.setOccurredAt(row.get("event_at", LocalDateTime.class));
                                    event.setOrderId(row.get("order_id", Long.class));
                                    event.setOrderCode(row.get("order_code", String.class));
                                    event.setCustomerName(row.get("customer_name", String.class));
                                    event.setNote(row.get("note", String.class));
                                    unit.getEvents().add(event);
                                }
                                return unitId;
                            })
                            .all()
                            .then(Mono.just(response));
                }));
    }

    @Transactional
    public Mono<Void> receiveIntoExistingBoxes(Long productId, Long purchaseId, LocalDateTime receivedAt,
                                               String notes, Map<Long, Integer> quantities) {
        if (quantities == null || quantities.isEmpty()) return Mono.empty();
        LocalDateTime eventAt = receivedAt == null ? LocalDateTime.now() : receivedAt;
        String eventNote = notes == null || notes.isBlank() ? "Unidad agregada a box existente" : notes;

        Mono<Integer> activeVariantCountMono = variantRepository.findByProductId(productId)
                .filter(v -> !Boolean.TRUE.equals(v.getDeleted()))
                .count()
                .map(c -> Math.max(1, c.intValue()));

        return Mono.zip(
                presentationRepository.findByProductId(productId)
                        .map(bp -> new PresentationInfo(bp.getBoxMode() == null ? "MIXED_TONES" : bp.getBoxMode(), bp.getTotalUnits()))
                        .defaultIfEmpty(new PresentationInfo("MIXED_TONES", 0)),
                activeVariantCountMono
        ).flatMap(tuple -> {
            PresentationInfo presentation = tuple.getT1();
            int activeVariants = tuple.getT2();
            int totalUnits = presentation.totalUnits() == null ? 0 : presentation.totalUnits();
            if (totalUnits <= 0) {
                return receive(productId, purchaseId, "UNITS", presentation.boxMode(), receivedAt, notes, quantities);
            }
            int maxPerVariant = "SINGLE_TONE".equals(presentation.boxMode())
                    ? totalUnits
                    : Math.max(1, totalUnits / activeVariants);

            return database.sql("""
                    SELECT b.id AS batch_id,
                           u.variant_id,
                           COUNT(u.id) AS current_count,
                           COALESCE(MAX(u.unit_number), 0) AS max_unit_number
                    FROM variant_stock_batch b
                    LEFT JOIN variant_stock_unit u ON u.batch_id = b.id
                    WHERE b.product_id = :productId
                      AND b.batch_type IN ('BOX', 'UNITS', 'MANUAL_IN', 'ORDER_RETURN')
                    GROUP BY b.id, u.variant_id, b.batch_type, b.received_at
                    ORDER BY CASE WHEN b.batch_type = 'ORDER_RETURN' THEN 1 ELSE 0 END ASC,
                             b.received_at ASC NULLS LAST, b.id ASC
                    """)
                    .bind("productId", productId)
                    .map((row, meta) -> new BatchVariantOccupancy(
                            row.get("batch_id", Long.class),
                            row.get("variant_id", Long.class),
                            row.get("current_count", Long.class).intValue(),
                            row.get("max_unit_number", Integer.class)))
                    .all()
                    .collectList()
                    .flatMap(rows -> {
                        Map<Long, Map<Long, int[]>> batchMap = new LinkedHashMap<>();
                        for (BatchVariantOccupancy row : rows) {
                            Map<Long, int[]> perVariant = batchMap.computeIfAbsent(row.batchId(), k -> new LinkedHashMap<>());
                            if (row.variantId() != null) {
                                perVariant.put(row.variantId(), new int[]{row.currentCount(), row.maxUnitNumber()});
                            }
                        }

                        List<ExistingBoxInsert> inserts = new ArrayList<>();
                        Map<Long, Integer> leftover = new LinkedHashMap<>();

                        for (Map.Entry<Long, Integer> entry : quantities.entrySet()) {
                            Long variantId = entry.getKey();
                            int remaining = entry.getValue() == null ? 0 : entry.getValue();
                            if (remaining <= 0) continue;

                            for (Map.Entry<Long, Map<Long, int[]>> batchEntry : batchMap.entrySet()) {
                                if (remaining <= 0) break;
                                Long batchId = batchEntry.getKey();
                                Map<Long, int[]> perVariant = batchEntry.getValue();
                                if ("SINGLE_TONE".equals(presentation.boxMode())
                                        && !perVariant.isEmpty()
                                        && !perVariant.containsKey(variantId)) {
                                    continue;
                                }
                                int[] stats = perVariant.getOrDefault(variantId, new int[]{0, 0});
                                int space = maxPerVariant - stats[0];
                                if (space <= 0) continue;

                                int toAdd = Math.min(remaining, space);
                                inserts.add(new ExistingBoxInsert(batchId, variantId, stats[1] + 1, toAdd));
                                perVariant.put(variantId, new int[]{stats[0] + toAdd, stats[1] + toAdd});
                                remaining -= toAdd;
                            }

                            if (remaining > 0) {
                                leftover.put(variantId, remaining);
                            }
                        }

                        return Flux.fromIterable(inserts)
                                .concatMap(ins -> database.sql("""
                                        WITH inserted AS (
                                            INSERT INTO variant_stock_unit(batch_id, variant_id, unit_number)
                                            SELECT :batchId, :variantId, :startNumber + gs.n - 1
                                            FROM generate_series(1, :quantity) AS gs(n)
                                            RETURNING id
                                        )
                                        INSERT INTO variant_stock_unit_event(unit_id, event_type, event_at, note)
                                        SELECT id, 'RECEIVED', :eventAt, :eventNote FROM inserted
                                        """)
                                        .bind("batchId", ins.batchId())
                                        .bind("variantId", ins.variantId())
                                        .bind("startNumber", ins.startNumber())
                                        .bind("quantity", ins.quantity())
                                        .bind("eventAt", eventAt)
                                        .bind("eventNote", eventNote)
                                        .fetch().rowsUpdated())
                                .then(Mono.defer(() -> leftover.isEmpty()
                                        ? Mono.empty()
                                        : receive(productId, purchaseId, "UNITS", presentation.boxMode(), receivedAt, notes, leftover)));
                    });
        });
    }

    @Transactional
    public Mono<Void> deleteBatch(Long productId, Long batchId) {
        return database.sql("SELECT id, purchase_id FROM variant_stock_batch WHERE id = :batchId AND product_id = :productId")
                .bind("batchId", batchId)
                .bind("productId", productId)
                .map((row, meta) -> new BatchRef(row.get("id", Long.class), row.get("purchase_id", Long.class)))
                .one()
                .switchIfEmpty(Mono.error(new ResponseStatusException(HttpStatus.NOT_FOUND, "No se encontró el box en este producto.")))
                .flatMap(batchRef -> database.sql("""
                        SELECT COUNT(*) AS ordered_count
                        FROM variant_stock_unit
                        WHERE batch_id = :batchId AND order_item_id IS NOT NULL
                        """)
                        .bind("batchId", batchId)
                        .map((row, meta) -> row.get("ordered_count", Long.class))
                        .one()
                        .flatMap(orderedCount -> {
                            if (orderedCount != null && orderedCount > 0) {
                                return Mono.error(new ResponseStatusException(HttpStatus.BAD_REQUEST,
                                        "No se puede eliminar este box porque tiene unidades asociadas a órdenes."));
                            }
                            return database.sql("""
                                    SELECT variant_id, COUNT(*) AS qty
                                    FROM variant_stock_unit
                                    WHERE batch_id = :batchId AND order_item_id IS NULL AND NOT manually_removed
                                    GROUP BY variant_id
                                    """)
                                    .bind("batchId", batchId)
                                    .map((row, meta) -> Map.entry(row.get("variant_id", Long.class), row.get("qty", Long.class).intValue()))
                                    .all()
                                    .concatMap(entry -> database.sql("UPDATE product_variant SET stock = GREATEST(0, stock - :qty) WHERE id = :variantId")
                                            .bind("qty", entry.getValue())
                                            .bind("variantId", entry.getKey())
                                            .fetch().rowsUpdated())
                                    .then(database.sql("DELETE FROM variant_stock_batch WHERE id = :batchId").bind("batchId", batchId).fetch().rowsUpdated())
                                    .then(Mono.defer(() -> batchRef.purchaseId() == null
                                            ? Mono.empty()
                                            : database.sql("""
                                                    DELETE FROM purchase p
                                                    WHERE p.id = :purchaseId
                                                      AND NOT EXISTS (SELECT 1 FROM variant_stock_batch b WHERE b.purchase_id = p.id)
                                                    """)
                                                    .bind("purchaseId", batchRef.purchaseId())
                                                    .fetch().rowsUpdated().then()));
                        }));
    }

    @Transactional
    public Mono<Void> deleteUnit(Long productId, Long unitId) {
        return database.sql("""
                SELECT u.id, u.batch_id, u.variant_id, u.order_item_id, u.manually_removed
                FROM variant_stock_unit u
                JOIN variant_stock_batch b ON b.id = u.batch_id
                WHERE u.id = :unitId AND b.product_id = :productId
                """)
                .bind("unitId", unitId)
                .bind("productId", productId)
                .map((row, meta) -> new UnitRef(
                        row.get("id", Long.class),
                        row.get("batch_id", Long.class),
                        row.get("variant_id", Long.class),
                        row.get("order_item_id", Long.class),
                        Boolean.TRUE.equals(row.get("manually_removed", Boolean.class))))
                .one()
                .switchIfEmpty(Mono.error(new ResponseStatusException(HttpStatus.NOT_FOUND, "No se encontró la unidad en este producto.")))
                .flatMap(unit -> {
                    if (unit.orderItemId() != null) {
                        return Mono.error(new ResponseStatusException(HttpStatus.BAD_REQUEST,
                                "No se puede eliminar una unidad asociada a una orden."));
                    }
                    Mono<Void> adjustStock = unit.manuallyRemoved()
                            ? Mono.empty()
                            : database.sql("UPDATE product_variant SET stock = GREATEST(0, stock - 1) WHERE id = :variantId")
                                    .bind("variantId", unit.variantId())
                                    .fetch().rowsUpdated().then();
                    return adjustStock
                            .then(database.sql("DELETE FROM variant_stock_unit WHERE id = :unitId").bind("unitId", unitId).fetch().rowsUpdated())
                            .then(database.sql("""
                                    DELETE FROM variant_stock_batch b
                                    WHERE b.id = :batchId
                                      AND NOT EXISTS (SELECT 1 FROM variant_stock_unit u WHERE u.batch_id = b.id)
                                    """).bind("batchId", unit.batchId()).fetch().rowsUpdated())
                            .then();
                });
    }

    @Transactional
    public Mono<Void> consolidateUntrackedReturnBatches() {
        return database.sql("SELECT DISTINCT product_id FROM variant_stock_batch WHERE batch_type = 'ORDER_RETURN'")
                .map((row, meta) -> row.get("product_id", Long.class))
                .all()
                .concatMap(this::consolidateUntrackedReturnBatchesForProduct)
                .then();
    }

    private Mono<Void> consolidateUntrackedReturnBatchesForProduct(Long productId) {
        Mono<Integer> activeVariantCountMono = variantRepository.findByProductId(productId)
                .filter(v -> !Boolean.TRUE.equals(v.getDeleted()))
                .count()
                .map(c -> Math.max(1, c.intValue()));

        return Mono.zip(
                presentationRepository.findByProductId(productId)
                        .map(bp -> new PresentationInfo(bp.getBoxMode() == null ? "MIXED_TONES" : bp.getBoxMode(), bp.getTotalUnits()))
                        .defaultIfEmpty(new PresentationInfo("MIXED_TONES", 0)),
                activeVariantCountMono
        ).flatMap(tuple -> {
            PresentationInfo presentation = tuple.getT1();
            int activeVariants = tuple.getT2();
            int totalUnits = presentation.totalUnits() == null ? 0 : presentation.totalUnits();
            if (totalUnits <= 0) return Mono.empty();
            int maxPerVariant = "SINGLE_TONE".equals(presentation.boxMode())
                    ? totalUnits
                    : Math.max(1, totalUnits / activeVariants);

            Mono<List<LooseUnitRef>> looseUnitsMono = database.sql("""
                    SELECT u.id AS unit_id, u.batch_id, u.variant_id
                    FROM variant_stock_unit u
                    JOIN variant_stock_batch b ON b.id = u.batch_id
                    WHERE b.product_id = :productId
                      AND b.batch_type = 'ORDER_RETURN'
                      AND u.order_item_id IS NULL
                      AND NOT u.manually_removed
                    ORDER BY b.received_at ASC NULLS LAST, b.id ASC, u.id ASC
                    """)
                    .bind("productId", productId)
                    .map((row, meta) -> new LooseUnitRef(
                            row.get("unit_id", Long.class),
                            row.get("batch_id", Long.class),
                            row.get("variant_id", Long.class)))
                    .all().collectList();

            Mono<List<BatchVariantOccupancy>> targetsMono = database.sql("""
                    SELECT b.id AS batch_id,
                           u.variant_id,
                           COUNT(u.id) AS current_count,
                           COALESCE(MAX(u.unit_number), 0) AS max_unit_number
                    FROM variant_stock_batch b
                    LEFT JOIN variant_stock_unit u ON u.batch_id = b.id
                    WHERE b.product_id = :productId
                      AND b.batch_type IN ('BOX', 'UNITS', 'MANUAL_IN', 'ORDER_RETURN')
                    GROUP BY b.id, u.variant_id, b.batch_type, b.received_at
                    ORDER BY CASE WHEN b.batch_type = 'ORDER_RETURN' THEN 1 ELSE 0 END ASC,
                             b.received_at ASC NULLS LAST, b.id ASC
                    """)
                    .bind("productId", productId)
                    .map((row, meta) -> new BatchVariantOccupancy(
                            row.get("batch_id", Long.class),
                            row.get("variant_id", Long.class),
                            row.get("current_count", Long.class).intValue(),
                            row.get("max_unit_number", Integer.class)))
                    .all().collectList();

            return Mono.zip(looseUnitsMono, targetsMono).flatMap(data -> {
                List<LooseUnitRef> looseUnits = data.getT1();
                if (looseUnits.isEmpty()) return Mono.empty();

                Map<Long, Map<Long, int[]>> batchMap = new LinkedHashMap<>();
                for (BatchVariantOccupancy row : data.getT2()) {
                    Map<Long, int[]> perVariant = batchMap.computeIfAbsent(row.batchId(), k -> new LinkedHashMap<>());
                    if (row.variantId() != null) {
                        perVariant.put(row.variantId(), new int[]{row.currentCount(), row.maxUnitNumber()});
                    }
                }

                List<UnitReassignment> moves = new ArrayList<>();
                for (LooseUnitRef unit : looseUnits) {
                    for (Map.Entry<Long, Map<Long, int[]>> batchEntry : batchMap.entrySet()) {
                        Long targetBatchId = batchEntry.getKey();
                        if (targetBatchId.equals(unit.batchId())) break; // ya está en el batch más prioritario posible
                        Map<Long, int[]> perVariant = batchEntry.getValue();
                        if ("SINGLE_TONE".equals(presentation.boxMode())
                                && !perVariant.isEmpty()
                                && !perVariant.containsKey(unit.variantId())) {
                            continue;
                        }
                        int[] stats = perVariant.getOrDefault(unit.variantId(), new int[]{0, 0});
                        if (stats[0] >= maxPerVariant) continue;

                        int nextUnitNumber = stats[1] + 1;
                        moves.add(new UnitReassignment(unit.unitId(), targetBatchId, nextUnitNumber));
                        perVariant.put(unit.variantId(), new int[]{stats[0] + 1, nextUnitNumber});

                        // descontar de su batch origen en el mapa en memoria
                        Map<Long, int[]> origin = batchMap.get(unit.batchId());
                        if (origin != null && origin.containsKey(unit.variantId())) {
                            int[] originStats = origin.get(unit.variantId());
                            originStats[0] = Math.max(0, originStats[0] - 1);
                            if (originStats[0] == 0) origin.remove(unit.variantId());
                        }
                        break;
                    }
                }

                return Flux.fromIterable(moves)
                        .concatMap(move -> database.sql("""
                                UPDATE variant_stock_unit
                                SET batch_id = :batchId, unit_number = :unitNumber
                                WHERE id = :unitId
                                """)
                                .bind("batchId", move.targetBatchId())
                                .bind("unitNumber", move.unitNumber())
                                .bind("unitId", move.unitId())
                                .fetch().rowsUpdated())
                        .then(database.sql("""
                                DELETE FROM variant_stock_batch b
                                WHERE b.product_id = :productId
                                  AND b.batch_type = 'ORDER_RETURN'
                                  AND NOT EXISTS (SELECT 1 FROM variant_stock_unit u WHERE u.batch_id = b.id)
                                """).bind("productId", productId).fetch().rowsUpdated().then());
            });
        });
    }

    @Transactional
    public Mono<OrderLinkResult> unlinkOrdersFromBoxes(Long productId) {
        return database.sql("""
                DELETE FROM variant_stock_unit u
                USING variant_stock_batch b
                WHERE u.batch_id = b.id
                  AND b.product_id = :productId
                  AND u.order_item_id IS NOT NULL
                """)
                .bind("productId", productId)
                .fetch().rowsUpdated()
                .flatMap(unlinked -> database.sql("""
                        DELETE FROM variant_stock_batch b
                        WHERE b.product_id = :productId
                          AND NOT EXISTS (SELECT 1 FROM variant_stock_unit u WHERE u.batch_id = b.id)
                        """)
                        .bind("productId", productId)
                        .fetch().rowsUpdated()
                        .map(removedBatches -> new OrderLinkResult(unlinked.intValue(), removedBatches.intValue())));
    }

    private Mono<Void> syncAvailableUnitsWithVariantStock(Long productId) {
        return variantRepository.findByProductId(productId)
                .filter(v -> !Boolean.TRUE.equals(v.getDeleted()))
                .concatMap(variant -> database.sql("""
                        SELECT COUNT(*) AS available
                        FROM variant_stock_unit u
                        JOIN variant_stock_batch b ON b.id = u.batch_id
                        WHERE b.product_id = :productId
                          AND u.variant_id = :variantId
                          AND u.order_item_id IS NULL
                          AND NOT u.manually_removed
                        """)
                        .bind("productId", productId)
                        .bind("variantId", variant.getId())
                        .map((row, meta) -> row.get("available", Long.class).intValue())
                        .one()
                        .flatMap(available -> {
                            int expected = Math.max(0, variant.getStock());
                            int excess = available - expected;
                            if (excess > 0) {
                                // Elimina unidades fantasma sobrantes priorizando las que no tienen eventos (saldo previo duplicado)
                                return database.sql("""
                                        WITH to_delete AS (
                                            SELECT u.id
                                            FROM variant_stock_unit u
                                            JOIN variant_stock_batch b ON b.id = u.batch_id
                                            WHERE b.product_id = :productId
                                              AND u.variant_id = :variantId
                                              AND u.order_item_id IS NULL
                                              AND NOT u.manually_removed
                                            ORDER BY
                                              CASE WHEN EXISTS (
                                                  SELECT 1 FROM variant_stock_unit_event e WHERE e.unit_id = u.id
                                              ) THEN 1 ELSE 0 END ASC,
                                              u.id DESC
                                            LIMIT :excess
                                        )
                                        DELETE FROM variant_stock_unit u
                                        USING to_delete
                                        WHERE u.id = to_delete.id
                                        """)
                                        .bind("productId", productId)
                                        .bind("variantId", variant.getId())
                                        .bind("excess", excess)
                                        .fetch().rowsUpdated().then();
                            }
                            if (excess < 0) {
                                return receiveIntoExistingBoxes(productId, null, LocalDateTime.now(),
                                        "Unidades ajustadas para coincidir con el stock actual",
                                        Map.of(variant.getId(), -excess));
                            }
                            return Mono.empty();
                        }))
                .then(database.sql("""
                        DELETE FROM variant_stock_batch b
                        WHERE b.product_id = :productId
                          AND NOT EXISTS (SELECT 1 FROM variant_stock_unit u WHERE u.batch_id = b.id)
                        """).bind("productId", productId).fetch().rowsUpdated().then());
    }

    @Transactional
    public Mono<OrderLinkResult> linkUnlinkedOrdersToBoxes(Long productId) {
        return syncAvailableUnitsWithVariantStock(productId)
                .then(Mono.defer(() -> {
                    Mono<Integer> activeVariantCountMono = variantRepository.findByProductId(productId)
                            .filter(v -> !Boolean.TRUE.equals(v.getDeleted()))
                            .count()
                            .map(c -> Math.max(1, c.intValue()));

                    return Mono.zip(
                            presentationRepository.findByProductId(productId)
                                    .map(bp -> new PresentationInfo(bp.getBoxMode() == null ? "MIXED_TONES" : bp.getBoxMode(), bp.getTotalUnits()))
                                    .defaultIfEmpty(new PresentationInfo("MIXED_TONES", 0)),
                            activeVariantCountMono
                    );
                })).flatMap(tuple -> {
            PresentationInfo presentation = tuple.getT1();
            int activeVariants = tuple.getT2();
            int totalUnits = presentation.totalUnits() == null ? 0 : presentation.totalUnits();
            if (totalUnits <= 0) {
                return Mono.error(new ResponseStatusException(HttpStatus.BAD_REQUEST,
                        "Primero configura la capacidad del box para poder vincular órdenes."));
            }
            int maxPerVariant = "SINGLE_TONE".equals(presentation.boxMode())
                    ? totalUnits
                    : Math.max(1, totalUnits / activeVariants);

            Mono<List<UnlinkedOrderItemRow>> unlinkedMono = database.sql("""
                    SELECT oi.id AS order_item_id,
                           oi.product_variant_id AS variant_id,
                           oi.quantity - COALESCE(linked.cnt, 0) AS missing_qty,
                           o.id AS order_id,
                           o.order_code,
                           o.customer_name,
                           o.created_at AS order_date
                    FROM order_item oi
                    JOIN product_variant pv ON pv.id = oi.product_variant_id
                    JOIN orders o ON o.id = oi.order_id
                    LEFT JOIN order_status os ON os.id = o.order_status_id
                    LEFT JOIN (
                        SELECT order_item_id, COUNT(*) AS cnt
                        FROM variant_stock_unit
                        WHERE order_item_id IS NOT NULL
                        GROUP BY order_item_id
                    ) linked ON linked.order_item_id = oi.id
                    WHERE pv.product_id = :productId
                      AND COALESCE(UPPER(os.code), '') NOT IN ('CANCELLED', 'QUOTE')
                      AND oi.quantity > COALESCE(linked.cnt, 0)
                    ORDER BY o.created_at ASC NULLS LAST, oi.id ASC
                    """)
                    .bind("productId", productId)
                    .map((row, meta) -> new UnlinkedOrderItemRow(
                            row.get("order_item_id", Long.class),
                            row.get("variant_id", Long.class),
                            row.get("missing_qty", Integer.class),
                            row.get("order_id", Long.class),
                            row.get("order_code", String.class),
                            row.get("customer_name", String.class),
                            row.get("order_date", LocalDateTime.class)))
                    .all().collectList();

            Mono<List<BatchVariantOccupancy>> batchesMono = database.sql("""
                    SELECT b.id AS batch_id,
                           u.variant_id,
                           COUNT(u.id) AS current_count,
                           COALESCE(MAX(u.unit_number), 0) AS max_unit_number
                    FROM variant_stock_batch b
                    LEFT JOIN variant_stock_unit u ON u.batch_id = b.id
                    WHERE b.product_id = :productId
                      AND b.batch_type IN ('BOX', 'UNITS', 'MANUAL_IN', 'ORDER_RETURN')
                    GROUP BY b.id, u.variant_id, b.received_at
                    ORDER BY b.received_at ASC NULLS LAST, b.id ASC
                    """)
                    .bind("productId", productId)
                    .map((row, meta) -> new BatchVariantOccupancy(
                            row.get("batch_id", Long.class),
                            row.get("variant_id", Long.class),
                            row.get("current_count", Long.class).intValue(),
                            row.get("max_unit_number", Integer.class)))
                    .all().collectList();

            return Mono.zip(unlinkedMono, batchesMono).flatMap(data -> {
                List<UnlinkedOrderItemRow> unlinkedRows = data.getT1();
                if (unlinkedRows.isEmpty()) return Mono.just(new OrderLinkResult(0, 0));

                Map<Long, Map<Long, int[]>> existingBatches = new LinkedHashMap<>();
                for (BatchVariantOccupancy row : data.getT2()) {
                    Map<Long, int[]> perVariant = existingBatches.computeIfAbsent(row.batchId(), k -> new LinkedHashMap<>());
                    if (row.variantId() != null) {
                        perVariant.put(row.variantId(), new int[]{row.currentCount(), row.maxUnitNumber()});
                    }
                }

                List<LinkedUnitInsert> existingInserts = new ArrayList<>();
                List<Map<Long, int[]>> overflowBatches = new ArrayList<>();
                List<List<LinkedUnitInsert>> overflowInserts = new ArrayList<>();

                for (UnlinkedOrderItemRow item : unlinkedRows) {
                    int qty = item.missingQty() == null ? 0 : item.missingQty();
                    for (int k = 0; k < qty; k++) {
                        boolean placed = false;
                        for (Map.Entry<Long, Map<Long, int[]>> entry : existingBatches.entrySet()) {
                            Map<Long, int[]> perVariant = entry.getValue();
                            if ("SINGLE_TONE".equals(presentation.boxMode())
                                    && !perVariant.isEmpty()
                                    && !perVariant.containsKey(item.variantId())) {
                                continue;
                            }
                            int[] stats = perVariant.getOrDefault(item.variantId(), new int[]{0, 0});
                            if (stats[0] >= maxPerVariant) continue;
                            int nextNum = stats[1] + 1;
                            existingInserts.add(new LinkedUnitInsert(
                                    entry.getKey(), item.variantId(), nextNum, item.orderItemId(),
                                    item.orderId(), item.orderCode(), item.customerName(), item.orderDate()));
                            perVariant.put(item.variantId(), new int[]{stats[0] + 1, nextNum});
                            placed = true;
                            break;
                        }
                        if (placed) continue;

                        // No cupo en ningún box existente -> acomodar en box parcial adicional
                        int overflowIdx = -1;
                        for (int i = 0; i < overflowBatches.size(); i++) {
                            Map<Long, int[]> perVariant = overflowBatches.get(i);
                            if ("SINGLE_TONE".equals(presentation.boxMode())
                                    && !perVariant.isEmpty()
                                    && !perVariant.containsKey(item.variantId())) {
                                continue;
                            }
                            int[] stats = perVariant.getOrDefault(item.variantId(), new int[]{0, 0});
                            if (stats[0] < maxPerVariant) {
                                overflowIdx = i;
                                break;
                            }
                        }
                        if (overflowIdx == -1) {
                            overflowIdx = overflowBatches.size();
                            overflowBatches.add(new LinkedHashMap<>());
                            overflowInserts.add(new ArrayList<>());
                        }
                        Map<Long, int[]> targetMap = overflowBatches.get(overflowIdx);
                        int[] stats = targetMap.getOrDefault(item.variantId(), new int[]{0, 0});
                        int nextNum = stats[1] + 1;
                        overflowInserts.get(overflowIdx).add(new LinkedUnitInsert(
                                null, item.variantId(), nextNum, item.orderItemId(),
                                item.orderId(), item.orderCode(), item.customerName(), item.orderDate()));
                        targetMap.put(item.variantId(), new int[]{stats[0] + 1, nextNum});
                    }
                }

                Mono<Void> insertExistingMono = Flux.fromIterable(existingInserts)
                        .concatMap(this::insertLinkedOrderUnit)
                        .then();

                Mono<Void> insertOverflowMono = Flux.fromIterable(overflowInserts)
                        .concatMap(units -> {
                            LocalDateTime batchDate = units.stream()
                                    .map(LinkedUnitInsert::orderDate)
                                    .filter(java.util.Objects::nonNull)
                                    .min(LocalDateTime::compareTo)
                                    .orElse(LocalDateTime.now());
                            return database.sql("""
                                    INSERT INTO variant_stock_batch(product_id, batch_type, box_mode, received_at, notes)
                                    VALUES (:productId, 'UNITS', :boxMode, :receivedAt, :notes)
                                    RETURNING id
                                    """)
                                    .bind("productId", productId)
                                    .bind("boxMode", presentation.boxMode())
                                    .bind("receivedAt", batchDate)
                                    .bind("notes", "Box parcial de órdenes vinculadas")
                                    .map((row, meta) -> row.get("id", Long.class))
                                    .one()
                                    .flatMap(newBatchId -> Flux.fromIterable(units)
                                            .concatMap(u -> insertLinkedOrderUnit(new LinkedUnitInsert(
                                                    newBatchId, u.variantId(), u.unitNumber(), u.orderItemId(),
                                                    u.orderId(), u.orderCode(), u.customerName(), u.orderDate())))
                                            .then());
                        })
                        .then();

                int totalLinked = existingInserts.size() + overflowInserts.stream().mapToInt(List::size).sum();
                int createdBatches = overflowInserts.size();
                return insertExistingMono
                        .then(insertOverflowMono)
                        .thenReturn(new OrderLinkResult(totalLinked, createdBatches));
            });
        });
    }

    private Mono<Void> insertLinkedOrderUnit(LinkedUnitInsert u) {
        LocalDateTime eventAt = u.orderDate() != null ? u.orderDate() : LocalDateTime.now();
        DatabaseClient.GenericExecuteSpec spec = database.sql("""
                WITH inserted AS (
                    INSERT INTO variant_stock_unit(batch_id, variant_id, unit_number, order_item_id)
                    VALUES (:batchId, :variantId, :unitNumber, :orderItemId)
                    RETURNING id
                )
                INSERT INTO variant_stock_unit_event(unit_id, event_type, event_at, order_id, order_code, customer_name, note)
                SELECT id, 'RESERVED', :eventAt, :orderId, :orderCode, :customerName,
                       'Orden histórica vinculada al box'
                FROM inserted
                """)
                .bind("batchId", u.batchId())
                .bind("variantId", u.variantId())
                .bind("unitNumber", u.unitNumber())
                .bind("orderItemId", u.orderItemId())
                .bind("eventAt", eventAt);
        spec = nullable(spec, "orderId", u.orderId(), Long.class);
        spec = nullable(spec, "orderCode", u.orderCode(), String.class);
        spec = nullable(spec, "customerName", u.customerName(), String.class);
        return spec.fetch().rowsUpdated().then();
    }

    public record OrderLinkResult(int unitsCount, int batchesCount) {}
    private record UnlinkedOrderItemRow(Long orderItemId, Long variantId, Integer missingQty, Long orderId,
                                        String orderCode, String customerName, LocalDateTime orderDate) {}
    private record LinkedUnitInsert(Long batchId, Long variantId, int unitNumber, Long orderItemId,
                                    Long orderId, String orderCode, String customerName, LocalDateTime orderDate) {}

    private record LooseUnitRef(Long unitId, Long batchId, Long variantId) {}
    private record UnitReassignment(Long unitId, Long targetBatchId, int unitNumber) {}

    private record PresentationInfo(String boxMode, Integer totalUnits) {}
    private record BatchVariantOccupancy(Long batchId, Long variantId, int currentCount, int maxUnitNumber) {}
    private record ExistingBoxInsert(Long batchId, Long variantId, int startNumber, int quantity) {}
    private record BatchRef(Long id, Long purchaseId) {}
    private record UnitRef(Long id, Long batchId, Long variantId, Long orderItemId, boolean manuallyRemoved) {}

    private Mono<Void> execute(String sql) {
        return database.sql(sql).fetch().rowsUpdated().then();
    }

    private DatabaseClient.GenericExecuteSpec nullable(DatabaseClient.GenericExecuteSpec spec,
            String name, Object value, Class<?> type) {
        return value == null ? spec.bindNull(name, type) : spec.bind(name, value);
    }
}
