package com.example.service.manager.product;

import com.example.dto.guest.response.product.CatalogFiltersResponse;
import com.example.dto.guest.response.product.FacetGroupResponse;
import org.springframework.r2dbc.core.DatabaseClient;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.math.BigDecimal;
import java.text.Normalizer;
import java.util.List;

@Service
public class ManagerProductFacetService {
    private final DatabaseClient db;
    public ManagerProductFacetService(DatabaseClient db) { this.db = db; }

    public Flux<FacetGroupResponse> getGroups(boolean activeOnly) {
        String active = activeOnly ? "WHERE active = TRUE" : "WHERE active = TRUE";
        return db.sql("SELECT id, name, slug FROM catalog_facet_group " + active + " ORDER BY position, id")
            .map((row, meta) -> new Group(row.get("id", Long.class), row.get("name", String.class), row.get("slug", String.class)))
            .all().concatMap(group -> db.sql(
                "SELECT fv.id, fv.name, fv.slug, COUNT(DISTINCT pf.product_id) AS product_count " +
                "FROM catalog_facet_value fv " +
                "LEFT JOIN product_facet_value pf ON pf.facet_value_id = fv.id " +
                "WHERE fv.group_id = :id AND fv.active = TRUE " +
                "GROUP BY fv.id, fv.name, fv.slug, fv.position " +
                "ORDER BY fv.position, fv.id")
                .bind("id", group.id())
                .map((row, meta) -> new FacetGroupResponse.FacetValueResponse(
                    row.get("id", Long.class),
                    row.get("name", String.class),
                    row.get("slug", String.class),
                    group.id(),
                    row.get("product_count", Long.class)))
                .all().collectList().map(values -> new FacetGroupResponse(group.id(), group.name(), group.slug(), values)));
    }

    public Flux<FacetGroupResponse> getGuestGroups(Long categoryId) {
        String categoryFilter = categoryId != null ? " AND p.category_id = :categoryId " : "";
        String valuesSql =
            "SELECT fv.id, fv.name, fv.slug, COUNT(DISTINCT p.id) AS product_count " +
            "FROM catalog_facet_value fv " +
            "JOIN product_facet_value pf ON pf.facet_value_id = fv.id " +
            "JOIN product p ON p.id = pf.product_id " +
            "WHERE fv.group_id = :groupId AND fv.active = TRUE AND p.active = TRUE " +
            categoryFilter +
            "AND EXISTS (SELECT 1 FROM product_variant pv WHERE pv.product_id = p.id AND pv.stock > 0 AND pv.deleted = FALSE) " +
            "GROUP BY fv.id, fv.name, fv.slug, fv.position " +
            "HAVING COUNT(DISTINCT p.id) > 0 " +
            "ORDER BY product_count DESC, fv.position, fv.id";

        return db.sql("SELECT id, name, slug FROM catalog_facet_group WHERE active = TRUE ORDER BY position, id")
            .map((row, meta) -> new Group(row.get("id", Long.class), row.get("name", String.class), row.get("slug", String.class)))
            .all()
            .concatMap(group -> {
                DatabaseClient.GenericExecuteSpec spec = db.sql(valuesSql).bind("groupId", group.id());
                if (categoryId != null) spec = spec.bind("categoryId", categoryId);
                return spec.map((row, meta) -> new FacetGroupResponse.FacetValueResponse(
                        row.get("id", Long.class),
                        row.get("name", String.class),
                        row.get("slug", String.class),
                        group.id(),
                        row.get("product_count", Long.class)))
                    .all().collectList()
                    .map(values -> new FacetGroupResponse(group.id(), group.name(), group.slug(), values));
            })
            .filter(group -> !group.values().isEmpty());
    }

    public Mono<CatalogFiltersResponse> getCatalogFilters(Long categoryId) {
        String categoryFilter = categoryId != null ? " AND p.category_id = :categoryId " : "";

        DatabaseClient.GenericExecuteSpec brandSpec = db.sql(
                "SELECT b.id, b.name, COUNT(DISTINCT p.id) AS product_count " +
                "FROM brand b " +
                "JOIN product p ON p.brand_id = b.id " +
                "WHERE p.active = TRUE " + categoryFilter +
                "AND EXISTS (SELECT 1 FROM product_variant pv WHERE pv.product_id = p.id AND pv.stock > 0 AND pv.deleted = FALSE) " +
                "GROUP BY b.id, b.name " +
                "ORDER BY product_count DESC, b.name ASC");
        if (categoryId != null) brandSpec = brandSpec.bind("categoryId", categoryId);
        Mono<List<CatalogFiltersResponse.BrandFilterOption>> brandsMono = brandSpec
                .map((row, meta) -> new CatalogFiltersResponse.BrandFilterOption(
                        row.get("id", Long.class),
                        row.get("name", String.class),
                        row.get("product_count", Long.class)))
                .all().collectList();

        DatabaseClient.GenericExecuteSpec priceSpec = db.sql(
                "SELECT MIN(pv.price) AS min_price, MAX(pv.price) AS max_price " +
                "FROM product_variant pv " +
                "JOIN product p ON p.id = pv.product_id " +
                "WHERE p.active = TRUE AND pv.stock > 0 AND pv.deleted = FALSE " + categoryFilter);
        if (categoryId != null) priceSpec = priceSpec.bind("categoryId", categoryId);
        Mono<CatalogFiltersResponse.PriceRange> priceMono = priceSpec
                .map((row, meta) -> new CatalogFiltersResponse.PriceRange(
                        row.get("min_price", BigDecimal.class),
                        row.get("max_price", BigDecimal.class)))
                .one()
                .defaultIfEmpty(new CatalogFiltersResponse.PriceRange(BigDecimal.ZERO, BigDecimal.ZERO));

        DatabaseClient.GenericExecuteSpec cleanRatingSpec = db.sql(
                "SELECT s.stars, COUNT(DISTINCT pr.product_id) AS product_count " +
                "FROM (VALUES (4), (3), (2), (1)) AS s(stars) " +
                "LEFT JOIN (" +
                "  SELECT r.product_id, AVG(r.rating) AS avg_rating " +
                "  FROM product_review r " +
                "  JOIN product p ON p.id = r.product_id " +
                "  WHERE r.status = 'APPROVED' AND p.active = TRUE " + categoryFilter +
                "  AND EXISTS (SELECT 1 FROM product_variant pv WHERE pv.product_id = p.id AND pv.stock > 0 AND pv.deleted = FALSE) " +
                "  GROUP BY r.product_id" +
                ") pr ON pr.avg_rating >= s.stars " +
                "GROUP BY s.stars HAVING COUNT(DISTINCT pr.product_id) > 0 ORDER BY s.stars DESC");
        if (categoryId != null) cleanRatingSpec = cleanRatingSpec.bind("categoryId", categoryId);
        Mono<List<CatalogFiltersResponse.RatingOption>> ratingsMono = cleanRatingSpec
                .map((row, meta) -> new CatalogFiltersResponse.RatingOption(
                        row.get("stars", Integer.class),
                        row.get("product_count", Long.class)))
                .all().collectList()
                .onErrorReturn(List.of());

        return Mono.zip(brandsMono, priceMono, getGuestGroups(categoryId).collectList(), ratingsMono)
                .map(tuple -> new CatalogFiltersResponse(tuple.getT1(), tuple.getT2(), tuple.getT3(), tuple.getT4()));
    }

    public Mono<FacetGroupResponse> createGroup(String name) {
        String clean = name == null ? "" : name.trim();
        if (clean.isBlank()) return Mono.error(new IllegalArgumentException("El nombre del grupo es obligatorio"));
        String slug = slug(clean);
        if (slug.isBlank()) return Mono.error(new IllegalArgumentException("El nombre del grupo no es válido"));
        return db.sql(
            "INSERT INTO catalog_facet_group(name, slug, position, active) " +
            "VALUES(:name, :slug, COALESCE((SELECT MAX(position) FROM catalog_facet_group), 0) + 1, TRUE) " +
            "ON CONFLICT(slug) DO UPDATE SET name = EXCLUDED.name, active = TRUE " +
            "RETURNING id, name, slug")
            .bind("name", clean).bind("slug", slug)
            .map((row, meta) -> new FacetGroupResponse(
                row.get("id", Long.class),
                row.get("name", String.class),
                row.get("slug", String.class),
                List.of()))
            .one();
    }

    public Mono<Void> deleteGroup(Long groupId) {
        return db.sql("DELETE FROM product_facet_value WHERE facet_value_id IN (SELECT id FROM catalog_facet_value WHERE group_id = :id)")
            .bind("id", groupId).then()
            .then(db.sql("UPDATE catalog_facet_value SET active = FALSE WHERE group_id = :id").bind("id", groupId).then())
            .then(db.sql("UPDATE catalog_facet_group SET active = FALSE WHERE id = :id").bind("id", groupId).then());
    }

    public Mono<Void> deleteValue(Long valueId) {
        return db.sql("DELETE FROM product_facet_value WHERE facet_value_id = :id").bind("id", valueId).then()
            .then(db.sql("UPDATE catalog_facet_value SET active = FALSE WHERE id = :id").bind("id", valueId).then());
    }

    public Mono<List<Long>> findProductIdsByFacetQuery(String query, Long categoryId) {
        String clean = query == null ? "" : query.trim();
        if (clean.isBlank()) return Mono.just(List.of());
        String categoryFilter = categoryId != null ? " AND p.category_id = :categoryId " : "";
        String sql =
            "SELECT DISTINCT p.id FROM product p " +
            "JOIN product_facet_value pf ON pf.product_id = p.id " +
            "JOIN catalog_facet_value fv ON fv.id = pf.facet_value_id " +
            "JOIN catalog_facet_group fg ON fg.id = fv.group_id " +
            "WHERE p.active = TRUE AND fv.active = TRUE AND fg.active = TRUE " +
            "AND (LOWER(fv.name) LIKE LOWER(:pattern) OR LOWER(fg.name) LIKE LOWER(:pattern)) " +
            categoryFilter +
            "AND EXISTS (SELECT 1 FROM product_variant pv WHERE pv.product_id = p.id AND pv.stock > 0 AND pv.deleted = FALSE)";
        DatabaseClient.GenericExecuteSpec spec = db.sql(sql).bind("pattern", "%" + clean + "%");
        if (categoryId != null) spec = spec.bind("categoryId", categoryId);
        return spec.map((row, meta) -> row.get("id", Long.class)).all().collectList();
    }

    public Mono<Long> addValue(String groupSlug, String name) {
        String clean = name == null ? "" : name.trim();
        if (clean.isBlank()) return Mono.error(new IllegalArgumentException("El nombre de la faceta es obligatorio"));
        String slug = slug(clean);
        return db.sql("INSERT INTO catalog_facet_value(group_id, name, slug) SELECT id, :name, :slug FROM catalog_facet_group WHERE slug = :group AND active = TRUE ON CONFLICT(group_id, slug) DO UPDATE SET name = EXCLUDED.name, active = TRUE RETURNING id")
            .bind("name", clean).bind("slug", slug).bind("group", groupSlug)
            .map((row, meta) -> row.get("id", Long.class)).one()
            .switchIfEmpty(Mono.error(new IllegalArgumentException("Grupo de facetas desconocido")));
    }

    public Flux<Long> getProductValueIds(Long productId) {
        return db.sql("SELECT facet_value_id FROM product_facet_value WHERE product_id = :id ORDER BY facet_value_id")
            .bind("id", productId).map((row, meta) -> row.get("facet_value_id", Long.class)).all();
    }

    public Mono<Void> setProductValues(Long productId, List<Long> valueIds) {
        List<Long> ids = valueIds == null ? List.of() : valueIds.stream().distinct().toList();
        return db.sql("DELETE FROM product_facet_value WHERE product_id = :id").bind("id", productId).then()
            .thenMany(Flux.fromIterable(ids).concatMap(valueId -> db.sql("INSERT INTO product_facet_value(product_id, facet_value_id) SELECT :product, id FROM catalog_facet_value WHERE id = :value AND active = TRUE ON CONFLICT DO NOTHING")
                .bind("product", productId).bind("value", valueId).then()))
            .then();
    }

    public Mono<List<Long>> findProductsMatching(List<Long> valueIds) {
        if (valueIds == null || valueIds.isEmpty()) return Mono.just(List.of());
        List<Long> ids = valueIds.stream().distinct().toList();
        List<String> names = java.util.stream.IntStream.range(0, ids.size()).mapToObj(i -> ":facet" + i).toList();
        String placeholders = String.join(",", names);
        String sql = "SELECT pf.product_id FROM product_facet_value pf JOIN catalog_facet_value fv ON fv.id = pf.facet_value_id " +
            "WHERE fv.active = TRUE AND fv.id IN (" + placeholders + ") GROUP BY pf.product_id " +
            "HAVING COUNT(DISTINCT fv.group_id) = (SELECT COUNT(DISTINCT group_id) FROM catalog_facet_value WHERE id IN (" + placeholders + "))";
        DatabaseClient.GenericExecuteSpec spec = db.sql(sql);
        for (int i = 0; i < ids.size(); i++) spec = spec.bind("facet" + i, ids.get(i));
        return spec.map((row, meta) -> row.get("product_id", Long.class)).all().collectList();
    }

    private String slug(String value) {
        return Normalizer.normalize(value, Normalizer.Form.NFD).replaceAll("\\p{M}", "")
            .toLowerCase().replaceAll("[^a-z0-9]+", "-").replaceAll("^-|-$", "");
    }
    private record Group(Long id, String name, String slug) {}
}
