package com.example.config;

import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.r2dbc.core.DatabaseClient;
import org.springframework.stereotype.Component;

@Component
public class CustomerGuestAccountInitializer implements ApplicationRunner {
    private final DatabaseClient database;

    public CustomerGuestAccountInitializer(DatabaseClient database) {
        this.database = database;
    }

    @Override
    public void run(ApplicationArguments args) {
        database.sql("ALTER TABLE customer ADD COLUMN IF NOT EXISTS guest_account_username VARCHAR(150) NULL").then()
                .then(database.sql("ALTER TABLE customer ADD COLUMN IF NOT EXISTS guest_account_email VARCHAR(255) NULL").then())
                .then(database.sql("CREATE INDEX IF NOT EXISTS ix_customer_guest_username ON customer (guest_account_username)").then())
                .then(database.sql("CREATE INDEX IF NOT EXISTS ix_customer_guest_email ON customer (LOWER(guest_account_email))").then())
                .block();
    }
}
