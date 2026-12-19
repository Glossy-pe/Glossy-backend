package com.example.config;

import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.r2dbc.core.DatabaseClient;
import org.springframework.stereotype.Component;

@Component
public class ProductReviewInitializer implements ApplicationRunner {
    private final DatabaseClient db;

    public ProductReviewInitializer(DatabaseClient db) {
        this.db = db;
    }

    @Override
    public void run(ApplicationArguments args) {
        db.sql("""
                CREATE TABLE IF NOT EXISTS customer_avatar (
                    username VARCHAR(180) PRIMARY KEY,
                    avatar_url TEXT NOT NULL,
                    updated_at TIMESTAMP NOT NULL DEFAULT NOW()
                )
                """).then()
            .then(db.sql("""
                CREATE TABLE IF NOT EXISTS product_review (
                    id BIGSERIAL PRIMARY KEY,
                    product_id BIGINT NOT NULL REFERENCES product(id) ON DELETE CASCADE,
                    author_username VARCHAR(180) NOT NULL,
                    author_name VARCHAR(120) NOT NULL,
                    author_email VARCHAR(180) NULL,
                    rating INTEGER NOT NULL CHECK (rating >= 1 AND rating <= 5),
                    title VARCHAR(160) NULL,
                    comment TEXT NOT NULL,
                    status VARCHAR(20) NOT NULL DEFAULT 'PENDING',
                    created_at TIMESTAMP NOT NULL DEFAULT NOW(),
                    moderated_at TIMESTAMP NULL
                )
                """).then())
            .then(db.sql("CREATE INDEX IF NOT EXISTS ix_product_review_product_status ON product_review(product_id, status, created_at DESC)").then())
            .then(db.sql("""
                CREATE TABLE IF NOT EXISTS product_review_media (
                    id BIGSERIAL PRIMARY KEY,
                    review_id BIGINT NOT NULL REFERENCES product_review(id) ON DELETE CASCADE,
                    media_url TEXT NOT NULL,
                    media_type VARCHAR(20) NOT NULL,
                    position INTEGER NOT NULL DEFAULT 0
                )
                """).then())
            .block();
    }
}
