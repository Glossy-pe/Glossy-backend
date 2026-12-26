package com.example.config;

import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.r2dbc.core.DatabaseClient;
import org.springframework.stereotype.Component;

@Component
public class ShalomSessionInitializer implements ApplicationRunner {
    private final DatabaseClient db;

    public ShalomSessionInitializer(DatabaseClient db) {
        this.db = db;
    }

    @Override
    public void run(ApplicationArguments args) {
        db.sql("""
                CREATE TABLE IF NOT EXISTS shalom_session (
                    id INTEGER PRIMARY KEY,
                    cookies_json TEXT NOT NULL,
                    expires_at TIMESTAMPTZ NULL,
                    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
                )
                """).then().block();
    }
}
