package com.example.auth;

import io.r2dbc.spi.Row;
import lombok.RequiredArgsConstructor;
import org.springframework.r2dbc.core.DatabaseClient;
import org.springframework.stereotype.Repository;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.util.HashSet;
import java.util.Set;

@Repository
@RequiredArgsConstructor
public class OAuthUserRepository {

    private static final String SELECT_COLUMNS =
            "SELECT id, username, password, email, name, phone, dni, address, " +
            "google_subject, password_set, cart_json, enabled FROM oauth_users ";

    private final DatabaseClient database;

    public Mono<OAuthUser> findByUsername(String username) {
        return database.sql(SELECT_COLUMNS + "WHERE username = :username")
                .bind("username", username)
                .map((row, meta) -> mapRow(row))
                .one()
                .flatMap(this::loadRoles);
    }

    public Mono<OAuthUser> findByEmailIgnoreCase(String email) {
        return database.sql(SELECT_COLUMNS + "WHERE LOWER(email) = LOWER(:email) LIMIT 1")
                .bind("email", email)
                .map((row, meta) -> mapRow(row))
                .one()
                .flatMap(this::loadRoles);
    }

    public Mono<OAuthUser> findByGoogleSubject(String googleSubject) {
        return database.sql(SELECT_COLUMNS + "WHERE google_subject = :googleSubject")
                .bind("googleSubject", googleSubject)
                .map((row, meta) -> mapRow(row))
                .one()
                .flatMap(this::loadRoles);
    }

    public Flux<OAuthUser> findAllByRole(String role) {
        return database.sql(
                        "SELECT DISTINCT u.id, u.username, u.password, u.email, u.name, u.phone, u.dni, u.address, " +
                        "u.google_subject, u.password_set, u.cart_json, u.enabled " +
                        "FROM oauth_users u " +
                        "INNER JOIN user_roles r ON r.user_id = u.id " +
                        "WHERE r.role = :role " +
                        "ORDER BY u.id ASC")
                .bind("role", role)
                .map((row, meta) -> mapRow(row))
                .all()
                .flatMap(this::loadRoles);
    }

    public Mono<Boolean> existsByUsername(String username) {
        return database.sql("SELECT COUNT(*) FROM oauth_users WHERE username = :username")
                .bind("username", username)
                .map((row, meta) -> row.get(0, Long.class))
                .one()
                .map(count -> count != null && count > 0)
                .defaultIfEmpty(false);
    }

    public Mono<Boolean> existsByEmailIgnoreCase(String email) {
        return database.sql("SELECT COUNT(*) FROM oauth_users WHERE LOWER(email) = LOWER(:email)")
                .bind("email", email)
                .map((row, meta) -> row.get(0, Long.class))
                .one()
                .map(count -> count != null && count > 0)
                .defaultIfEmpty(false);
    }

    public Mono<Boolean> existsByEmailIgnoreCaseAndIdNot(String email, Long id) {
        return database.sql("SELECT COUNT(*) FROM oauth_users WHERE LOWER(email) = LOWER(:email) AND id <> :id")
                .bind("email", email)
                .bind("id", id)
                .map((row, meta) -> row.get(0, Long.class))
                .one()
                .map(count -> count != null && count > 0)
                .defaultIfEmpty(false);
    }

    public Mono<OAuthUser> save(OAuthUser user) {
        if (user.getId() == null) {
            return insert(user);
        }
        return update(user);
    }

    private Mono<OAuthUser> insert(OAuthUser user) {
        DatabaseClient.GenericExecuteSpec spec = database.sql(
                "INSERT INTO oauth_users (username, password, email, name, phone, dni, address, " +
                "google_subject, password_set, cart_json, enabled) " +
                "VALUES (:username, :password, :email, :name, :phone, :dni, :address, " +
                ":googleSubject, :passwordSet, :cartJson, :enabled) RETURNING id");
        spec = bindUserFields(spec, user);
        return spec.map((row, meta) -> row.get("id", Long.class))
                .one()
                .flatMap(id -> {
                    user.setId(id);
                    return replaceRoles(id, user.getRoles()).thenReturn(user);
                });
    }

    private Mono<OAuthUser> update(OAuthUser user) {
        DatabaseClient.GenericExecuteSpec spec = database.sql(
                "UPDATE oauth_users SET username = :username, password = :password, email = :email, " +
                "name = :name, phone = :phone, dni = :dni, address = :address, " +
                "google_subject = :googleSubject, password_set = :passwordSet, " +
                "cart_json = :cartJson, enabled = :enabled WHERE id = :id")
                .bind("id", user.getId());
        spec = bindUserFields(spec, user);
        return spec.fetch().rowsUpdated()
                .then(replaceRoles(user.getId(), user.getRoles()))
                .thenReturn(user);
    }

    private DatabaseClient.GenericExecuteSpec bindUserFields(DatabaseClient.GenericExecuteSpec spec, OAuthUser user) {
        spec = spec.bind("username", user.getUsername())
                .bind("password", user.getPassword())
                .bind("email", user.getEmail())
                .bind("passwordSet", user.isPasswordSet())
                .bind("enabled", user.isEnabled());
        spec = bindNullable(spec, "name", user.getName());
        spec = bindNullable(spec, "phone", user.getPhone());
        spec = bindNullable(spec, "dni", user.getDni());
        spec = bindNullable(spec, "address", user.getAddress());
        spec = bindNullable(spec, "googleSubject", user.getGoogleSubject());
        spec = bindNullable(spec, "cartJson", user.getCartJson() != null ? user.getCartJson() : "[]");
        return spec;
    }

    private DatabaseClient.GenericExecuteSpec bindNullable(
            DatabaseClient.GenericExecuteSpec spec, String name, String value) {
        return value == null ? spec.bindNull(name, String.class) : spec.bind(name, value);
    }

    private Mono<OAuthUser> loadRoles(OAuthUser user) {
        return database.sql("SELECT role FROM user_roles WHERE user_id = :userId")
                .bind("userId", user.getId())
                .map((row, meta) -> row.get("role", String.class))
                .all()
                .collectList()
                .map(roles -> {
                    user.setRoles(new HashSet<>(roles));
                    return user;
                });
    }

    private Mono<Void> replaceRoles(Long userId, Set<String> roles) {
        Set<String> safeRoles = roles == null ? Set.of() : roles;
        return database.sql("DELETE FROM user_roles WHERE user_id = :userId")
                .bind("userId", userId)
                .fetch()
                .rowsUpdated()
                .thenMany(Flux.fromIterable(safeRoles))
                .concatMap(role -> database.sql("INSERT INTO user_roles (user_id, role) VALUES (:userId, :role)")
                        .bind("userId", userId)
                        .bind("role", role)
                        .fetch()
                        .rowsUpdated())
                .then();
    }

    private OAuthUser mapRow(Row row) {
        Boolean passwordSet = row.get("password_set", Boolean.class);
        Boolean enabled = row.get("enabled", Boolean.class);
        String cartJson = row.get("cart_json", String.class);
        return OAuthUser.builder()
                .id(row.get("id", Long.class))
                .username(row.get("username", String.class))
                .password(row.get("password", String.class))
                .email(row.get("email", String.class))
                .name(row.get("name", String.class))
                .phone(row.get("phone", String.class))
                .dni(row.get("dni", String.class))
                .address(row.get("address", String.class))
                .googleSubject(row.get("google_subject", String.class))
                .passwordSet(passwordSet == null || passwordSet)
                .cartJson(cartJson != null ? cartJson : "[]")
                .enabled(enabled == null || enabled)
                .roles(new HashSet<>())
                .build();
    }
}
