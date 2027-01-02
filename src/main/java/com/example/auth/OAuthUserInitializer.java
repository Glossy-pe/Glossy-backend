package com.example.auth;

import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.r2dbc.core.DatabaseClient;
import org.springframework.stereotype.Component;

import java.util.Set;

@Component
@RequiredArgsConstructor
public class OAuthUserInitializer implements ApplicationRunner {

    private final DatabaseClient database;
    private final OAuthUserService userService;

    @Value("${APP_USER_USERNAME:}")
    private String seedUsername;

    @Value("${APP_USER_PASSWORD:}")
    private String seedPassword;

    @Value("${APP_USER_EMAIL:}")
    private String seedEmail;

    @Override
    public void run(ApplicationArguments args) {
        database.sql(
                "CREATE TABLE IF NOT EXISTS oauth_users (" +
                "id BIGSERIAL PRIMARY KEY, " +
                "username VARCHAR(255) NOT NULL UNIQUE, " +
                "password VARCHAR(255) NOT NULL, " +
                "email VARCHAR(255) NOT NULL, " +
                "name VARCHAR(255), " +
                "phone VARCHAR(255), " +
                "dni VARCHAR(255), " +
                "address VARCHAR(255), " +
                "google_subject VARCHAR(255) UNIQUE, " +
                "password_set BOOLEAN NOT NULL DEFAULT true, " +
                "cart_json TEXT DEFAULT '[]', " +
                "enabled BOOLEAN NOT NULL DEFAULT true" +
                ")").then()
                .then(database.sql(
                        "CREATE TABLE IF NOT EXISTS user_roles (" +
                        "user_id BIGINT NOT NULL REFERENCES oauth_users(id) ON DELETE CASCADE, " +
                        "role VARCHAR(255)" +
                        ")").then())
                .block();

        if (!seedUsername.isBlank() && !seedPassword.isBlank() && !seedEmail.isBlank()) {
            userService.createUser(seedUsername.trim(), seedPassword, seedEmail.trim(), Set.of("USER"))
                    .onErrorComplete()
                    .block();
        }
    }
}
