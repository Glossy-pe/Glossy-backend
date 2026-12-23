package com.example.service.discount;

import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.r2dbc.core.DatabaseClient;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDateTime;
import java.util.Locale;
import java.util.Set;

@Service
@RequiredArgsConstructor
public class DiscountCampaignService {
    private static final Set<String> VALID_KINDS = Set.of("GLOBAL", "WEB", "COUPON");
    private static final Set<String> VALID_TYPES = Set.of("PERCENT", "FIXED");

    private final DatabaseClient database;

    public Flux<DiscountCampaignDto> listAll() {
        return database.sql("""
                SELECT id, name, kind, code, discount_type, discount_value, min_order_total,
                       max_uses, used_count, starts_at, ends_at, active, terms, created_at, updated_at
                FROM discount_campaign
                ORDER BY active DESC, id DESC
                """)
                .map((row, meta) -> mapRow(row))
                .all();
    }

    public Mono<DiscountCampaignDto> create(SaveDiscountRequest req) {
        NormalizedRequest norm = validateAndNormalize(req);
        Mono<Void> checkCode = norm.code() == null
                ? Mono.empty()
                : ensureCodeUnique(norm.code(), null);

        return checkCode.then(Mono.defer(() -> {
            DatabaseClient.GenericExecuteSpec spec = database.sql("""
                    INSERT INTO discount_campaign
                        (name, kind, code, discount_type, discount_value, min_order_total, max_uses, starts_at, ends_at, active, terms, created_at, updated_at)
                    VALUES
                        (:name, :kind, :code, :discountType, :discountValue, :minOrderTotal, :maxUses, :startsAt, :endsAt, :active, :terms, NOW(), NOW())
                    RETURNING id, name, kind, code, discount_type, discount_value, min_order_total,
                              max_uses, used_count, starts_at, ends_at, active, terms, created_at, updated_at
                    """)
                    .bind("name", norm.name())
                    .bind("kind", norm.kind())
                    .bind("discountType", norm.discountType())
                    .bind("discountValue", norm.discountValue())
                    .bind("active", norm.active());
            spec = bindNullable(spec, "code", norm.code(), String.class);
            spec = bindNullable(spec, "minOrderTotal", norm.minOrderTotal(), BigDecimal.class);
            spec = bindNullable(spec, "maxUses", norm.maxUses(), Integer.class);
            spec = bindNullable(spec, "startsAt", norm.startsAt(), LocalDateTime.class);
            spec = bindNullable(spec, "endsAt", norm.endsAt(), LocalDateTime.class);
            spec = bindNullable(spec, "terms", norm.terms(), String.class);
            return spec.map((row, meta) -> mapRow(row)).one();
        }));
    }

    public Mono<DiscountCampaignDto> update(Long id, SaveDiscountRequest req) {
        NormalizedRequest norm = validateAndNormalize(req);
        Mono<Void> checkCode = norm.code() == null
                ? Mono.empty()
                : ensureCodeUnique(norm.code(), id);

        return checkCode.then(Mono.defer(() -> {
            DatabaseClient.GenericExecuteSpec spec = database.sql("""
                    UPDATE discount_campaign
                    SET name = :name,
                        kind = :kind,
                        code = :code,
                        discount_type = :discountType,
                        discount_value = :discountValue,
                        min_order_total = :minOrderTotal,
                        max_uses = :maxUses,
                        starts_at = :startsAt,
                        ends_at = :endsAt,
                        active = :active,
                        terms = :terms,
                        updated_at = NOW()
                    WHERE id = :id
                    RETURNING id, name, kind, code, discount_type, discount_value, min_order_total,
                              max_uses, used_count, starts_at, ends_at, active, terms, created_at, updated_at
                    """)
                    .bind("id", id)
                    .bind("name", norm.name())
                    .bind("kind", norm.kind())
                    .bind("discountType", norm.discountType())
                    .bind("discountValue", norm.discountValue())
                    .bind("active", norm.active());
            spec = bindNullable(spec, "code", norm.code(), String.class);
            spec = bindNullable(spec, "minOrderTotal", norm.minOrderTotal(), BigDecimal.class);
            spec = bindNullable(spec, "maxUses", norm.maxUses(), Integer.class);
            spec = bindNullable(spec, "startsAt", norm.startsAt(), LocalDateTime.class);
            spec = bindNullable(spec, "endsAt", norm.endsAt(), LocalDateTime.class);
            spec = bindNullable(spec, "terms", norm.terms(), String.class);
            return spec.map((row, meta) -> mapRow(row)).one()
                    .switchIfEmpty(Mono.error(new ResponseStatusException(HttpStatus.NOT_FOUND, "Descuento no encontrado.")));
        }));
    }

    public Mono<DiscountCampaignDto> toggleActive(Long id) {
        return database.sql("""
                UPDATE discount_campaign
                SET active = NOT active, updated_at = NOW()
                WHERE id = :id
                RETURNING id, name, kind, code, discount_type, discount_value, min_order_total,
                          max_uses, used_count, starts_at, ends_at, active, terms, created_at, updated_at
                """)
                .bind("id", id)
                .map((row, meta) -> mapRow(row))
                .one()
                .switchIfEmpty(Mono.error(new ResponseStatusException(HttpStatus.NOT_FOUND, "Descuento no encontrado.")));
    }

    public Mono<Void> delete(Long id) {
        return database.sql("DELETE FROM discount_campaign WHERE id = :id")
                .bind("id", id)
                .fetch()
                .rowsUpdated()
                .flatMap(rows -> rows > 0
                        ? Mono.empty()
                        : Mono.error(new ResponseStatusException(HttpStatus.NOT_FOUND, "Descuento no encontrado.")));
    }

    /** Devuelve la campaña automática (GLOBAL o WEB) vigente con mayor porcentaje de descuento. */
    public Mono<ActiveAutoDiscount> getBestActiveAutoWebDiscount() {
        return database.sql("""
                SELECT id, name, kind, discount_value, starts_at, ends_at, terms
                FROM discount_campaign
                WHERE active = TRUE
                  AND kind IN ('GLOBAL', 'WEB')
                  AND discount_type = 'PERCENT'
                  AND discount_value > 0
                  AND (starts_at IS NULL OR starts_at <= NOW())
                  AND (ends_at IS NULL OR ends_at >= NOW())
                ORDER BY discount_value DESC, id DESC
                LIMIT 1
                """)
                .map((row, meta) -> new ActiveAutoDiscount(
                        row.get("id", Long.class),
                        row.get("name", String.class),
                        row.get("kind", String.class),
                        row.get("discount_value", BigDecimal.class),
                        row.get("starts_at", LocalDateTime.class),
                        row.get("ends_at", LocalDateTime.class),
                        row.get("terms", String.class)
                ))
                .one();
    }

    public Mono<CouponValidationResult> validateCoupon(String rawCode, BigDecimal eligibleBaseSubtotal) {
        String code = rawCode == null ? "" : rawCode.trim().toUpperCase(Locale.ROOT);
        if (code.isEmpty()) {
            return Mono.error(new ResponseStatusException(HttpStatus.BAD_REQUEST, "Ingresa un código de cupón."));
        }
        BigDecimal safeSubtotal = eligibleBaseSubtotal != null && eligibleBaseSubtotal.compareTo(BigDecimal.ZERO) > 0
                ? eligibleBaseSubtotal.setScale(2, RoundingMode.HALF_UP)
                : BigDecimal.ZERO;
        if (safeSubtotal.compareTo(BigDecimal.ZERO) <= 0) {
            return Mono.error(new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, "Los cupones no aplican sobre promos o packs por plantilla."));
        }

        return database.sql("""
                SELECT id, name, kind, code, discount_type, discount_value, min_order_total,
                       max_uses, used_count, starts_at, ends_at, active, terms, created_at, updated_at
                FROM discount_campaign
                WHERE kind = 'COUPON' AND UPPER(code) = :code
                LIMIT 1
                """)
                .bind("code", code)
                .map((row, meta) -> mapRow(row))
                .one()
                .switchIfEmpty(Mono.error(new ResponseStatusException(HttpStatus.NOT_FOUND, "El cupón no existe.")))
                .flatMap(coupon -> {
                    LocalDateTime now = LocalDateTime.now();
                    if (!coupon.active()) {
                        return Mono.error(new ResponseStatusException(HttpStatus.BAD_REQUEST, "Este cupón está desactivado."));
                    }
                    if (coupon.startsAt() != null && now.isBefore(coupon.startsAt())) {
                        return Mono.error(new ResponseStatusException(HttpStatus.BAD_REQUEST, "Este cupón aún no está vigente."));
                    }
                    if (coupon.endsAt() != null && now.isAfter(coupon.endsAt())) {
                        return Mono.error(new ResponseStatusException(HttpStatus.BAD_REQUEST, "Este cupón ha expirado."));
                    }
                    if (coupon.maxUses() != null && coupon.usedCount() >= coupon.maxUses()) {
                        return Mono.error(new ResponseStatusException(HttpStatus.BAD_REQUEST, "Este cupón alcanzó su límite de usos."));
                    }
                    if (coupon.minOrderTotal() != null && safeSubtotal.compareTo(coupon.minOrderTotal()) < 0) {
                        return Mono.error(new ResponseStatusException(
                                HttpStatus.BAD_REQUEST,
                                "Compra mínima de S/ " + coupon.minOrderTotal().setScale(2, RoundingMode.HALF_UP) + " en productos elegibles para usar este cupón."));
                    }

                    BigDecimal discountAmount;
                    if ("FIXED".equalsIgnoreCase(coupon.discountType())) {
                        discountAmount = coupon.discountValue().min(safeSubtotal).setScale(2, RoundingMode.HALF_UP);
                    } else {
                        discountAmount = safeSubtotal
                                .multiply(coupon.discountValue())
                                .divide(BigDecimal.valueOf(100), 2, RoundingMode.HALF_UP)
                                .min(safeSubtotal);
                    }
                    BigDecimal finalTotal = safeSubtotal.subtract(discountAmount).max(BigDecimal.ZERO).setScale(2, RoundingMode.HALF_UP);
                    return Mono.just(new CouponValidationResult(
                            coupon.id(),
                            coupon.code(),
                            coupon.name(),
                            coupon.discountType(),
                            coupon.discountValue(),
                            discountAmount,
                            finalTotal,
                            coupon.terms()
                    ));
                });
    }

    public Mono<Void> incrementCouponUse(Long couponId) {
        if (couponId == null) return Mono.empty();
        return database.sql("UPDATE discount_campaign SET used_count = used_count + 1, updated_at = NOW() WHERE id = :id")
                .bind("id", couponId)
                .fetch()
                .rowsUpdated()
                .then();
    }

    private Mono<Void> ensureCodeUnique(String code, Long excludeId) {
        String sql = excludeId == null
                ? "SELECT id FROM discount_campaign WHERE UPPER(code) = UPPER(:code) LIMIT 1"
                : "SELECT id FROM discount_campaign WHERE UPPER(code) = UPPER(:code) AND id <> :excludeId LIMIT 1";
        DatabaseClient.GenericExecuteSpec spec = database.sql(sql).bind("code", code);
        if (excludeId != null) spec = spec.bind("excludeId", excludeId);
        return spec.map((row, meta) -> row.get("id", Long.class))
                .one()
                .flatMap(existingId -> Mono.<Void>error(new ResponseStatusException(
                        HttpStatus.CONFLICT, "Ya existe un cupón con el código \"" + code + "\".")));
    }

    private NormalizedRequest validateAndNormalize(SaveDiscountRequest req) {
        if (req == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Datos del descuento requeridos.");
        }
        String name = req.name() == null ? "" : req.name().trim();
        if (name.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "El nombre del descuento es obligatorio.");
        }
        String kind = req.kind() == null ? "WEB" : req.kind().trim().toUpperCase(Locale.ROOT);
        if (!VALID_KINDS.contains(kind)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Tipo de campaña inválido (GLOBAL, WEB o COUPON).");
        }
        String discountType = req.discountType() == null ? "PERCENT" : req.discountType().trim().toUpperCase(Locale.ROOT);
        if (!VALID_TYPES.contains(discountType)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Tipo de valor inválido (PERCENT o FIXED).");
        }
        if (!"COUPON".equals(kind) && !"PERCENT".equals(discountType)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Los descuentos globales y web deben ser en porcentaje (%).");
        }
        BigDecimal value = req.discountValue();
        if (value == null || value.compareTo(BigDecimal.ZERO) <= 0) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "El valor del descuento debe ser mayor a 0.");
        }
        if ("PERCENT".equals(discountType) && value.compareTo(BigDecimal.valueOf(95)) > 0) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "El porcentaje máximo permitido es 95%.");
        }
        String code = null;
        if ("COUPON".equals(kind)) {
            code = req.code() == null ? "" : req.code().trim().toUpperCase(Locale.ROOT).replaceAll("\\s+", "");
            if (code.length() < 3) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "El código del cupón debe tener al menos 3 caracteres.");
            }
        }
        if (req.startsAt() != null && req.endsAt() != null && !req.endsAt().isAfter(req.startsAt())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "La fecha de fin debe ser posterior a la fecha de inicio.");
        }
        BigDecimal minOrder = req.minOrderTotal() != null && req.minOrderTotal().compareTo(BigDecimal.ZERO) > 0
                ? req.minOrderTotal().setScale(2, RoundingMode.HALF_UP)
                : null;
        Integer maxUses = req.maxUses() != null && req.maxUses() > 0 ? req.maxUses() : null;
        boolean active = req.active() == null || req.active();
        String terms = req.terms() != null && !req.terms().trim().isEmpty() ? req.terms().trim() : null;
        return new NormalizedRequest(
                name, kind, code, discountType,
                value.setScale(2, RoundingMode.HALF_UP),
                minOrder, maxUses, req.startsAt(), req.endsAt(), active, terms
        );
    }

    private DiscountCampaignDto mapRow(io.r2dbc.spi.Row row) {
        return new DiscountCampaignDto(
                row.get("id", Long.class),
                row.get("name", String.class),
                row.get("kind", String.class),
                row.get("code", String.class),
                row.get("discount_type", String.class),
                row.get("discount_value", BigDecimal.class),
                row.get("min_order_total", BigDecimal.class),
                row.get("max_uses", Integer.class),
                row.get("used_count", Integer.class) != null ? row.get("used_count", Integer.class) : 0,
                row.get("starts_at", LocalDateTime.class),
                row.get("ends_at", LocalDateTime.class),
                Boolean.TRUE.equals(row.get("active", Boolean.class)),
                row.get("terms", String.class),
                row.get("created_at", LocalDateTime.class),
                row.get("updated_at", LocalDateTime.class)
        );
    }

    private DatabaseClient.GenericExecuteSpec bindNullable(
            DatabaseClient.GenericExecuteSpec spec, String name, Object value, Class<?> type) {
        return value == null ? spec.bindNull(name, type) : spec.bind(name, value);
    }

    private record NormalizedRequest(
            String name, String kind, String code, String discountType, BigDecimal discountValue,
            BigDecimal minOrderTotal, Integer maxUses, LocalDateTime startsAt, LocalDateTime endsAt,
            boolean active, String terms
    ) {}

    public record SaveDiscountRequest(
            String name,
            String kind,
            String code,
            String discountType,
            BigDecimal discountValue,
            BigDecimal minOrderTotal,
            Integer maxUses,
            LocalDateTime startsAt,
            LocalDateTime endsAt,
            Boolean active,
            String terms
    ) {}

    public record DiscountCampaignDto(
            Long id,
            String name,
            String kind,
            String code,
            String discountType,
            BigDecimal discountValue,
            BigDecimal minOrderTotal,
            Integer maxUses,
            int usedCount,
            LocalDateTime startsAt,
            LocalDateTime endsAt,
            boolean active,
            String terms,
            LocalDateTime createdAt,
            LocalDateTime updatedAt
    ) {}

    public record ActiveAutoDiscount(
            Long id,
            String name,
            String kind,
            BigDecimal percent,
            LocalDateTime startsAt,
            LocalDateTime endsAt,
            String terms
    ) {}

    public record CouponValidationResult(
            Long couponId,
            String code,
            String name,
            String discountType,
            BigDecimal discountValue,
            BigDecimal discountAmount,
            BigDecimal finalTotal,
            String terms
    ) {}
}
