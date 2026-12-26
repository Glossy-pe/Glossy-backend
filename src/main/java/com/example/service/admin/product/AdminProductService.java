package com.example.service.admin.product;

import com.example.dto.admin.response.page.PageResponse;
import com.example.dto.admin.response.product.AdminProductSummaryResponse;
import com.example.dto.manager.response.product.ManagerProductResponse;
import com.example.service.manager.product.ManagerProductService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.r2dbc.core.DatabaseClient;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Mono;

import java.math.BigDecimal;
import java.time.LocalDateTime;

@Service
public class AdminProductService {

    @Autowired
    private DatabaseClient databaseClient;

    @Autowired
    private ManagerProductService managerProductService;

    public Mono<PageResponse<AdminProductSummaryResponse>> getProducts(
            int page, int size, String status, String query) {
        int safePage = Math.max(page, 0);
        int safeSize = Math.min(Math.max(size, 1), 60);
        long offset = (long) safePage * safeSize;
        String safeStatus = status == null ? "deleted" : status.trim().toLowerCase();
        String trimmedQuery = query != null ? query.trim() : "";
        boolean hasQuery = !trimmedQuery.isEmpty();

        StringBuilder where = new StringBuilder(" WHERE 1=1 ");
        if ("deleted".equals(safeStatus)) {
            where.append(" AND COALESCE(p.deleted, false) = true ");
        } else if ("active".equals(safeStatus)) {
            where.append(" AND COALESCE(p.deleted, false) = false ");
        }

        if (hasQuery) {
            where.append("""
                     AND (
                         LOWER(COALESCE(p.name, '')) LIKE :qPattern
                         OR LOWER(COALESCE(p.label, '')) LIKE :qPattern
                         OR CAST(p.id AS TEXT) = :qExact
                     )
                    """);
        }

        String orderBy = "deleted".equals(safeStatus)
                ? " ORDER BY p.deleted_at DESC NULLS LAST, p.id DESC "
                : " ORDER BY COALESCE(p.deleted, false) DESC, p.deleted_at DESC NULLS LAST, p.id DESC ";

        String countSql = "SELECT COUNT(*) AS total FROM product p " + where;
        String dataSql = """
                SELECT
                    p.id,
                    p.name,
                    p.description,
                    p.label,
                    p.active,
                    COALESCE(p.deleted, false) AS deleted,
                    p.deleted_at,
                    p.category_id,
                    c.name AS category_name,
                    (
                        SELECT pi.url
                        FROM product_image pi
                        WHERE pi.product_id = p.id
                        ORDER BY COALESCE(pi.main_image, false) DESC, COALESCE(pi.position, 999999) ASC, pi.id ASC
                        LIMIT 1
                    ) AS main_image_url,
                    vs.min_price,
                    COALESCE(vs.total_stock, 0) AS total_stock,
                    COALESCE(vs.variant_count, 0) AS variant_count
                FROM product p
                LEFT JOIN category c ON c.id = p.category_id
                LEFT JOIN (
                    SELECT
                        pv.product_id,
                        MIN(pv.price) AS min_price,
                        COALESCE(SUM(pv.stock), 0) AS total_stock,
                        COUNT(*) AS variant_count
                    FROM product_variant pv
                    WHERE COALESCE(pv.deleted, false) = false
                    GROUP BY pv.product_id
                ) vs ON vs.product_id = p.id
                """ + where + orderBy + " LIMIT :limit OFFSET :offset ";

        DatabaseClient.GenericExecuteSpec countSpec = databaseClient.sql(countSql);
        DatabaseClient.GenericExecuteSpec dataSpec = databaseClient.sql(dataSql)
                .bind("limit", safeSize)
                .bind("offset", offset);

        if (hasQuery) {
            String pattern = "%" + trimmedQuery.toLowerCase() + "%";
            countSpec = countSpec.bind("qPattern", pattern).bind("qExact", trimmedQuery);
            dataSpec = dataSpec.bind("qPattern", pattern).bind("qExact", trimmedQuery);
        }

        Mono<Long> totalMono = countSpec
                .map((row, meta) -> {
                    Number n = row.get("total", Number.class);
                    return n != null ? n.longValue() : 0L;
                })
                .one()
                .defaultIfEmpty(0L);

        Mono<java.util.List<AdminProductSummaryResponse>> listMono = dataSpec
                .map((row, meta) -> new AdminProductSummaryResponse(
                        row.get("id", Long.class),
                        row.get("name", String.class),
                        row.get("description", String.class),
                        row.get("label", String.class),
                        row.get("active", Boolean.class),
                        Boolean.TRUE.equals(row.get("deleted", Boolean.class)),
                        row.get("deleted_at", LocalDateTime.class),
                        row.get("category_id", Long.class),
                        row.get("category_name", String.class),
                        row.get("main_image_url", String.class),
                        row.get("min_price", BigDecimal.class),
                        row.get("total_stock", Number.class) != null ? row.get("total_stock", Number.class).intValue() : 0,
                        row.get("variant_count", Number.class) != null ? row.get("variant_count", Number.class).intValue() : 0
                ))
                .all()
                .collectList();

        return Mono.zip(totalMono, listMono)
                .map(tuple -> PageResponse.of(tuple.getT2(), safePage, safeSize, tuple.getT1()));
    }

    public Mono<ManagerProductResponse> restoreProduct(Long id) {
        return managerProductService.restore(id);
    }
}
