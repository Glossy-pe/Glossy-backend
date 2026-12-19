package com.example.config;

import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.r2dbc.core.DatabaseClient;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Mono;

@Component
public class ProductFacetInitializer implements ApplicationRunner {
    private final DatabaseClient db;

    public ProductFacetInitializer(DatabaseClient db) { this.db = db; }

    @Override public void run(ApplicationArguments args) {
        db.sql("CREATE TABLE IF NOT EXISTS catalog_facet_group (id BIGSERIAL PRIMARY KEY, name VARCHAR(80) NOT NULL, slug VARCHAR(80) NOT NULL UNIQUE, position INTEGER NOT NULL DEFAULT 0, active BOOLEAN NOT NULL DEFAULT TRUE)").then()
        .then(db.sql("CREATE TABLE IF NOT EXISTS catalog_facet_value (id BIGSERIAL PRIMARY KEY, group_id BIGINT NOT NULL REFERENCES catalog_facet_group(id), name VARCHAR(100) NOT NULL, slug VARCHAR(120) NOT NULL, position INTEGER NOT NULL DEFAULT 0, active BOOLEAN NOT NULL DEFAULT TRUE, UNIQUE(group_id, slug))").then())
        .then(db.sql("CREATE TABLE IF NOT EXISTS product_facet_value (product_id BIGINT NOT NULL REFERENCES product(id) ON DELETE CASCADE, facet_value_id BIGINT NOT NULL REFERENCES catalog_facet_value(id) ON DELETE CASCADE, PRIMARY KEY(product_id, facet_value_id))").then())
        .block();
    }

    private String slug(String value) {
        return java.text.Normalizer.normalize(value, java.text.Normalizer.Form.NFD)
                .replaceAll("\\p{M}", "").toLowerCase().replaceAll("[^a-z0-9]+", "-")
                .replaceAll("^-|-$", "");
    }
}
