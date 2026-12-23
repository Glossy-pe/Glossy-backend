package com.example.config;

import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.r2dbc.core.DatabaseClient;
import org.springframework.stereotype.Component;

@Component
public class DiscountCampaignInitializer implements ApplicationRunner {
    private final DatabaseClient database;

    public DiscountCampaignInitializer(DatabaseClient database) {
        this.database = database;
    }

    @Override
    public void run(ApplicationArguments args) {
        database.sql("""
                CREATE TABLE IF NOT EXISTS discount_campaign (
                    id BIGSERIAL PRIMARY KEY,
                    name VARCHAR(120) NOT NULL,
                    kind VARCHAR(20) NOT NULL,
                    code VARCHAR(50) NULL,
                    discount_type VARCHAR(20) NOT NULL DEFAULT 'PERCENT',
                    discount_value NUMERIC(10,2) NOT NULL,
                    min_order_total NUMERIC(10,2) NULL,
                    max_uses INTEGER NULL,
                    used_count INTEGER NOT NULL DEFAULT 0,
                    starts_at TIMESTAMP NULL,
                    ends_at TIMESTAMP NULL,
                    active BOOLEAN NOT NULL DEFAULT TRUE,
                    terms TEXT NULL,
                    created_at TIMESTAMP NOT NULL DEFAULT NOW(),
                    updated_at TIMESTAMP NOT NULL DEFAULT NOW()
                )
                """).then()
                .then(database.sql("ALTER TABLE discount_campaign ADD COLUMN IF NOT EXISTS terms TEXT NULL").then())
                .then(database.sql("CREATE UNIQUE INDEX IF NOT EXISTS ux_discount_campaign_code ON discount_campaign (UPPER(code)) WHERE code IS NOT NULL").then())
                .then(database.sql("CREATE INDEX IF NOT EXISTS ix_discount_campaign_kind_active ON discount_campaign (kind, active)").then())
                .block();
    }
}
