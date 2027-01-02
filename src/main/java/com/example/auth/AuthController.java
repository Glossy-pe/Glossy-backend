package com.example.auth;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.nimbusds.jose.jwk.JWKSet;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;

import java.time.Duration;
import java.time.Instant;
import java.util.*;
import java.util.stream.Collectors;

@RestController
@RequestMapping("/auth")
@RequiredArgsConstructor
public class AuthController {

    private final OAuthUserService userService;
    private final JwtEncoder jwtEncoder;
    private final JWKSet jwkSet;
    private final ObjectMapper objectMapper;
    private final WebClient googleWebClient = WebClient.create("https://oauth2.googleapis.com");

    @Value("${google.client-id:571000702808-b5uvvvelnaff0hbhkfrctitkr6rc7kse.apps.googleusercontent.com}")
    private String googleClientId;

    @Value("${security.token-ttl-days:365}")
    private long tokenTtlDays;

    @Value("${security.manager-emails:ricardoyalico26@gmail.com,rominagamarra615@gmail.com,ricardo27@gmail.com}")
    private String managerEmails;

    @GetMapping("/jwks")
    public Map<String, Object> jwks() {
        return jwkSet.toJSONObject();
    }

    @PostMapping("/login")
    public Mono<ResponseEntity<?>> login(@RequestBody AuthDtos.LoginRequest loginRequest) {
        String username = loginRequest.getUsername() == null ? "" : loginRequest.getUsername().trim();
        String password = loginRequest.getPassword() == null ? "" : loginRequest.getPassword();
        return userService.findByUsernameOptional(username)
                .filter(user -> user.isEnabled() && userService.matchesPassword(password, user.getPassword()))
                .filter(user -> isAllowedManagerEmail(user.getEmail()))
                .flatMap(user -> {
                    if (user.getRoles().contains("CUSTOMER")) {
                        user.getRoles().add("MANAGER");
                        user.getRoles().add("USER");
                        return userService.save(user);
                    }
                    return Mono.just(user);
                })
                .<ResponseEntity<?>>map(user -> {
                    String roles = user.getRoles().stream()
                            .map(role -> "ROLE_" + role)
                            .collect(Collectors.joining(","));
                    return ResponseEntity.ok(loginResponse(user, roles, "Login exitoso"));
                })
                .switchIfEmpty(Mono.fromSupplier(() -> ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                        .body(Map.of(
                                "error", "Credenciales inválidas",
                                "message", "Usuario o contraseña incorrectos"
                        ))));
    }

    @PostMapping("/google")
    public Mono<ResponseEntity<?>> googleLogin(@RequestBody Map<String, String> request) {
        if (googleClientId == null || googleClientId.isBlank()) {
            return Mono.just(ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                    .body(Map.of("message", "Google Login no está configurado")));
        }
        String credential = request.get("credential");
        if (credential == null || credential.isBlank()) {
            return Mono.just(ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                    .body(Map.of("message", "No se pudo iniciar sesión con esa cuenta de Google")));
        }

        return verifyGoogleToken(credential)
                .flatMap(claims -> {
                    String email = String.valueOf(claims.get("email")).trim().toLowerCase(Locale.ROOT);
                    if (!isAllowedManagerEmail(email)) {
                        return Mono.<ResponseEntity<?>>just(ResponseEntity.status(HttpStatus.FORBIDDEN)
                                .body(Map.of("message", "Este correo no está autorizado para ingresar al manager")));
                    }
                    String name = claims.get("name") == null ? email : String.valueOf(claims.get("name"));
                    String googleSubject = String.valueOf(claims.get("sub"));

                    return userService.findByGoogleSubject(googleSubject)
                            .switchIfEmpty(Mono.defer(() -> userService.findByEmail(email)))
                            .switchIfEmpty(Mono.defer(() -> userService.createUser(
                                    email, UUID.randomUUID().toString(), email, Set.of("USER", "MANAGER"))
                                    .map(created -> {
                                        created.setPasswordSet(false);
                                        return created;
                                    })))
                            .flatMap(user -> {
                                user.getRoles().add("USER");
                                user.getRoles().add("MANAGER");
                                user.setGoogleSubject(googleSubject);
                                if (user.getName() == null || user.getName().isBlank()
                                        || user.getName().equals(user.getUsername())) {
                                    user.setName(name);
                                }
                                return userService.save(user);
                            })
                            .<ResponseEntity<?>>map(user -> {
                                String roles = user.getRoles().stream()
                                        .map(role -> "ROLE_" + role)
                                        .collect(Collectors.joining(","));
                                return ResponseEntity.ok(loginResponse(user, roles, "Login con Google exitoso"));
                            });
                })
                .onErrorResume(ex -> Mono.just(ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                        .body(Map.of("message", "No se pudo iniciar sesión con esa cuenta de Google"))));
    }

    @PostMapping("/guest/register")
    public Mono<ResponseEntity<?>> registerGuest(@RequestBody Map<String, String> request) {
        String name;
        String email;
        String password;
        try {
            name = required(request, "name");
            email = required(request, "email").toLowerCase(Locale.ROOT);
            password = required(request, "password");
            if (!email.matches("^[^\\s@]+@[^\\s@]+\\.[^\\s@]+$")) {
                throw new IllegalArgumentException("Ingresa un correo válido");
            }
            if (password.length() < 8) {
                throw new IllegalArgumentException("La contraseña debe tener al menos 8 caracteres");
            }
        } catch (IllegalArgumentException ex) {
            return Mono.just(ResponseEntity.badRequest().body(Map.of("message", ex.getMessage())));
        }

        return userService.createUser(email, password, email, Set.of("CUSTOMER"))
                .flatMap(user -> {
                    user.setName(name);
                    user.setPhone(trimToNull(request.get("phone")));
                    user.setDni(trimToNull(request.get("dni")));
                    user.setAddress(trimToNull(request.get("address")));
                    return userService.save(user);
                })
                .<ResponseEntity<?>>map(user -> ResponseEntity.status(HttpStatus.CREATED)
                        .body(loginResponse(user, "ROLE_CUSTOMER", "Cuenta creada")))
                .onErrorResume(IllegalStateException.class, ex ->
                        Mono.just(ResponseEntity.status(HttpStatus.CONFLICT)
                                .body(Map.of("message", "Ese correo ya tiene una cuenta"))));
    }

    @PostMapping("/guest/login")
    public Mono<ResponseEntity<?>> guestLogin(@RequestBody Map<String, String> request) {
        String email = request.getOrDefault("email", "").trim().toLowerCase(Locale.ROOT);
        String password = request.getOrDefault("password", "");
        return userService.findByEmail(email)
                .filter(user -> user.isEnabled()
                        && user.getRoles().contains("CUSTOMER")
                        && userService.matchesPassword(password, user.getPassword()))
                .<ResponseEntity<?>>map(user -> ResponseEntity.ok(
                        loginResponse(user, "ROLE_CUSTOMER", "Inicio de sesión exitoso")))
                .switchIfEmpty(Mono.fromSupplier(() -> ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                        .body(Map.of("message", "Correo o contraseña incorrectos"))));
    }

    @PostMapping("/guest/google")
    public Mono<ResponseEntity<?>> guestGoogleLogin(@RequestBody Map<String, String> request) {
        if (googleClientId == null || googleClientId.isBlank()) {
            return Mono.just(ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                    .body(Map.of("message", "Google Login no está configurado")));
        }
        String credential = request.get("credential");
        if (credential == null || credential.isBlank()) {
            return Mono.just(ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                    .body(Map.of("message", "No se pudo crear o iniciar la cuenta de cliente con Google")));
        }

        return verifyGoogleToken(credential)
                .flatMap(claims -> {
                    String email = String.valueOf(claims.get("email")).trim().toLowerCase(Locale.ROOT);
                    String googleSubject = String.valueOf(claims.get("sub"));
                    String name = claims.get("name") == null ? email : String.valueOf(claims.get("name"));

                    return userService.findByGoogleSubject(googleSubject)
                            .switchIfEmpty(Mono.defer(() -> userService.findByEmail(email)))
                            .flatMap(existing -> {
                                if (!existing.getRoles().contains("CUSTOMER")) {
                                    return Mono.<ResponseEntity<?>>just(ResponseEntity.status(HttpStatus.CONFLICT)
                                            .body(Map.of("message",
                                                    "Ese correo ya pertenece a una cuenta manager. Usa otro correo para tu cuenta cliente.")));
                                }
                                existing.setGoogleSubject(googleSubject);
                                if (existing.getName() == null || existing.getName().isBlank()
                                        || existing.getName().equals(existing.getUsername())) {
                                    existing.setName(name);
                                }
                                return userService.save(existing)
                                        .<ResponseEntity<?>>map(saved -> ResponseEntity.ok(
                                                loginResponse(saved, "ROLE_CUSTOMER", "Cuenta de cliente vinculada con Google")));
                            })
                            .switchIfEmpty(Mono.defer(() -> userService.createUser(
                                            email, UUID.randomUUID().toString(), email, Set.of("CUSTOMER"))
                                    .flatMap(created -> {
                                        created.setPasswordSet(false);
                                        created.setGoogleSubject(googleSubject);
                                        created.setName(name);
                                        return userService.save(created);
                                    })
                                    .<ResponseEntity<?>>map(saved -> ResponseEntity.ok(
                                            loginResponse(saved, "ROLE_CUSTOMER", "Cuenta de cliente vinculada con Google")))));
                })
                .onErrorResume(ex -> Mono.just(ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                        .body(Map.of("message", "No se pudo crear o iniciar la cuenta de cliente con Google"))));
    }

    @GetMapping("/guest/profile")
    public Mono<ResponseEntity<?>> guestProfile(Authentication authentication) {
        return requireGuest(authentication.getName())
                .<ResponseEntity<?>>map(user -> ResponseEntity.ok(guestProfilePayload(user)))
                .onErrorResume(BadCredentialsException.class, ex ->
                        Mono.just(ResponseEntity.status(HttpStatus.UNAUTHORIZED).body(Map.of("message", ex.getMessage()))));
    }

    @PutMapping("/guest/profile")
    public Mono<ResponseEntity<?>> updateGuestProfile(
            Authentication authentication,
            @RequestBody Map<String, String> request) {
        return requireGuest(authentication.getName())
                .flatMap(user -> userService.updateGuestProfile(user.getUsername(), request))
                .<ResponseEntity<?>>map(user -> ResponseEntity.ok(guestProfilePayload(user)))
                .onErrorResume(IllegalArgumentException.class, ex ->
                        Mono.just(ResponseEntity.badRequest().body(Map.of("message", ex.getMessage()))))
                .onErrorResume(BadCredentialsException.class, ex ->
                        Mono.just(ResponseEntity.status(HttpStatus.UNAUTHORIZED).body(Map.of("message", ex.getMessage()))));
    }

    @PutMapping("/guest/password")
    public Mono<ResponseEntity<?>> changeGuestPassword(
            Authentication authentication,
            @RequestBody Map<String, String> request) {
        return requireGuest(authentication.getName())
                .flatMap(user -> userService.updatePassword(
                        user.getUsername(), request.get("currentPassword"), request.get("newPassword")))
                .<ResponseEntity<?>>map(user -> ResponseEntity.ok(Map.of("message", "Contraseña actualizada")))
                .onErrorResume(IllegalArgumentException.class, ex ->
                        Mono.just(ResponseEntity.badRequest().body(Map.of("message", ex.getMessage()))))
                .onErrorResume(BadCredentialsException.class, ex ->
                        Mono.just(ResponseEntity.status(HttpStatus.UNAUTHORIZED).body(Map.of("message", ex.getMessage()))));
    }

    @GetMapping("/guest/cart")
    public Mono<ResponseEntity<?>> getGuestCart(Authentication authentication) {
        return requireGuest(authentication.getName())
                .<ResponseEntity<?>>map(user -> ResponseEntity.ok(readCart(user.getCartJson())))
                .onErrorResume(BadCredentialsException.class, ex ->
                        Mono.just(ResponseEntity.status(HttpStatus.UNAUTHORIZED).body(Map.of("message", ex.getMessage()))));
    }

    @PutMapping("/guest/cart")
    public Mono<ResponseEntity<?>> saveGuestCart(
            Authentication authentication,
            @RequestBody List<Map<String, Object>> lines) {
        if (lines == null || lines.size() > 100) {
            return Mono.just(ResponseEntity.badRequest()
                    .body(Map.of("message", "El carrito supera el límite permitido")));
        }
        List<Map<String, Object>> safeLines = new ArrayList<>();
        for (Map<String, Object> line : lines) {
            if (line == null) continue;
            Object productId = line.get("productId");
            Object variantId = line.get("variantId");
            Object quantity = line.get("quantity");
            Object audience = line.get("audience");
            if (!(productId instanceof Number) || !(variantId instanceof Number) || !(quantity instanceof Number)
                    || !("retail".equals(audience) || "wholesale".equals(audience))) continue;
            int safeQuantity = ((Number) quantity).intValue();
            if (safeQuantity < 1) continue;
            Map<String, Object> safeLine = new LinkedHashMap<>();
            for (String key : List.of("key", "productId", "productName", "productSlug", "variantId", "toneName",
                    "price", "quantity", "imageUrl", "audience")) {
                if (line.containsKey(key)) safeLine.put(key, line.get(key));
            }
            safeLine.put("quantity", safeQuantity);
            safeLines.add(safeLine);
        }

        return requireGuest(authentication.getName())
                .flatMap(user -> {
                    try {
                        user.setCartJson(objectMapper.writeValueAsString(safeLines));
                    } catch (Exception ex) {
                        return Mono.error(ex);
                    }
                    return userService.save(user).thenReturn(safeLines);
                })
                .<ResponseEntity<?>>map(ResponseEntity::ok)
                .onErrorResume(BadCredentialsException.class, ex ->
                        Mono.just(ResponseEntity.status(HttpStatus.UNAUTHORIZED).body(Map.of("message", ex.getMessage()))))
                .onErrorResume(ex -> Mono.just(ResponseEntity.internalServerError()
                        .body(Map.of("message", "No se pudo guardar el carrito"))));
    }

    @GetMapping("/manager/guest-customers")
    public Mono<ResponseEntity<?>> getRegisteredGuestCustomers(Authentication authentication) {
        return userService.findByUsername(authentication.getName())
                .flatMap(manager -> {
                    if (!isAllowedManagerEmail(manager.getEmail())) {
                        return Mono.error(new AccessDeniedException(
                                "Este correo no está autorizado para ingresar al manager"));
                    }
                    if (manager.getRoles().contains("CUSTOMER") && !manager.getRoles().contains("MANAGER")) {
                        return Mono.error(new AccessDeniedException("Se requiere una cuenta manager"));
                    }
                    if (!manager.getRoles().contains("MANAGER") && !manager.getRoles().contains("USER")) {
                        return Mono.error(new AccessDeniedException("Se requiere una cuenta manager"));
                    }
                    return userService.findAllCustomers()
                            .map(user -> {
                                Map<String, Object> customer = new LinkedHashMap<>();
                                customer.put("username", user.getUsername());
                                customer.put("name", nullToEmpty(user.getName()));
                                customer.put("email", nullToEmpty(user.getEmail()));
                                customer.put("phone", nullToEmpty(user.getPhone()));
                                customer.put("dni", nullToEmpty(user.getDni()));
                                customer.put("address", nullToEmpty(user.getAddress()));
                                customer.put("cart", readCart(user.getCartJson()));
                                return customer;
                            })
                            .collectList()
                            .<ResponseEntity<?>>map(ResponseEntity::ok);
                })
                .onErrorResume(AccessDeniedException.class, ex ->
                        Mono.just(ResponseEntity.status(HttpStatus.FORBIDDEN).body(Map.of("message", ex.getMessage()))));
    }

    @GetMapping("/profile")
    public Mono<ResponseEntity<?>> profile(Authentication authentication) {
        return userService.findByUsername(authentication.getName())
                .<ResponseEntity<?>>map(user -> ResponseEntity.ok(profilePayload(user)));
    }

    @PutMapping("/profile")
    public Mono<ResponseEntity<?>> updateProfile(
            Authentication authentication,
            @RequestBody Map<String, String> request) {
        return userService.findByUsername(authentication.getName())
                .flatMap(currentUser -> {
                    if (isManagerAccount(currentUser) && !isAllowedManagerEmail(request.get("email"))) {
                        return Mono.<ResponseEntity<?>>just(ResponseEntity.status(HttpStatus.FORBIDDEN)
                                .body(Map.of("message", "El correo del manager debe estar en la lista permitida")));
                    }
                    return userService.updateProfile(
                                    authentication.getName(), request.get("name"), request.get("email"))
                            .<ResponseEntity<?>>map(user -> ResponseEntity.ok(profilePayload(user)));
                })
                .onErrorResume(IllegalArgumentException.class, ex ->
                        Mono.just(ResponseEntity.badRequest().body(Map.of("message", ex.getMessage()))));
    }

    @PutMapping("/password")
    public Mono<ResponseEntity<?>> changePassword(
            Authentication authentication,
            @RequestBody Map<String, String> request) {
        return userService.updatePassword(
                        authentication.getName(), request.get("currentPassword"), request.get("newPassword"))
                .<ResponseEntity<?>>map(user -> ResponseEntity.ok(Map.of("message", "Contraseña actualizada")))
                .onErrorResume(IllegalArgumentException.class, ex ->
                        Mono.just(ResponseEntity.badRequest().body(Map.of("message", ex.getMessage()))));
    }

    @PostMapping("/token")
    public Mono<ResponseEntity<?>> getToken(@RequestBody AuthDtos.LoginRequest loginRequest) {
        String username = loginRequest.getUsername() == null ? "" : loginRequest.getUsername().trim();
        String password = loginRequest.getPassword() == null ? "" : loginRequest.getPassword();
        return userService.findByUsernameOptional(username)
                .filter(user -> user.isEnabled() && userService.matchesPassword(password, user.getPassword()))
                .<ResponseEntity<?>>map(user -> ResponseEntity.ok(AuthDtos.TokenResponse.builder()
                        .username(user.getUsername())
                        .authenticated(true)
                        .message("Usa /api/auth/login para obtener tu accessToken")
                        .build()))
                .switchIfEmpty(Mono.fromSupplier(() -> ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                        .body(Map.of("error", "Credenciales inválidas"))));
    }

    @GetMapping("/me")
    public Mono<ResponseEntity<?>> getCurrentUser(Authentication authentication) {
        if (authentication == null || !authentication.isAuthenticated()) {
            return Mono.just(ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                    .body(Map.of("error", "No autenticado")));
        }
        Map<String, Object> user = new HashMap<>();
        user.put("username", authentication.getName());
        user.put("authorities", authentication.getAuthorities());
        user.put("authenticated", true);
        return Mono.just(ResponseEntity.ok(user));
    }

    @PostMapping("/logout")
    public Mono<ResponseEntity<?>> logout() {
        return Mono.just(ResponseEntity.ok(Map.of(
                "message", "Sesión cerrada exitosamente",
                "success", true
        )));
    }

    private Mono<Map<?, ?>> verifyGoogleToken(String credential) {
        return googleWebClient.get()
                .uri("/tokeninfo?id_token={token}", credential)
                .retrieve()
                .bodyToMono(Map.class)
                .flatMap(claims -> {
                    if (claims == null
                            || !googleClientId.equals(claims.get("aud"))
                            || !"true".equals(String.valueOf(claims.get("email_verified")))) {
                        return Mono.error(new BadCredentialsException("La cuenta de Google no pudo verificarse"));
                    }
                    return Mono.just((Map<?, ?>) claims);
                });
    }

    private AuthDtos.LoginResponse loginResponse(OAuthUser user, String roles, String message) {
        Instant now = Instant.now();
        Instant expiresAt = now.plus(Duration.ofDays(Math.max(1, tokenTtlDays)));
        String token = jwtEncoder.encode(JwtEncoderParameters.from(
                JwsHeader.with(SignatureAlgorithm.RS256).build(),
                JwtClaimsSet.builder()
                        .subject(user.getUsername())
                        .issuedAt(now)
                        .expiresAt(expiresAt)
                        .claim("scope", roles)
                        .claim("email", user.getEmail())
                        .build())).getTokenValue();
        return AuthDtos.LoginResponse.builder()
                .username(user.getUsername())
                .email(user.getEmail())
                .roles(roles)
                .message(message)
                .authenticated(true)
                .accessToken(token)
                .build();
    }

    private Map<String, Object> profilePayload(OAuthUser user) {
        return Map.of(
                "username", user.getUsername(),
                "name", user.getName() == null ? "" : user.getName(),
                "email", user.getEmail()
        );
    }

    private Map<String, Object> guestProfilePayload(OAuthUser user) {
        return Map.of(
                "username", user.getUsername(),
                "name", nullToEmpty(user.getName()),
                "email", nullToEmpty(user.getEmail()),
                "phone", nullToEmpty(user.getPhone()),
                "dni", nullToEmpty(user.getDni()),
                "address", nullToEmpty(user.getAddress())
        );
    }

    private Mono<OAuthUser> requireGuest(String username) {
        return userService.findByUsername(username)
                .flatMap(user -> {
                    if (!user.getRoles().contains("CUSTOMER")) {
                        return Mono.error(new BadCredentialsException("Se requiere una cuenta de cliente"));
                    }
                    return Mono.just(user);
                });
    }

    private String required(Map<String, String> request, String key) {
        String value = request.get(key);
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("El campo " + key + " es obligatorio");
        }
        return value.trim();
    }

    private String trimToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    private String nullToEmpty(String value) {
        return value == null ? "" : value;
    }

    private boolean isAllowedManagerEmail(String email) {
        if (email == null || email.isBlank()) return false;
        String normalizedEmail = email.trim().toLowerCase(Locale.ROOT);
        return Arrays.stream(managerEmails.split(","))
                .map(String::trim)
                .map(e -> e.toLowerCase(Locale.ROOT))
                .anyMatch(normalizedEmail::equals);
    }

    private boolean isManagerAccount(OAuthUser user) {
        return user.getRoles().contains("MANAGER")
                || (user.getRoles().contains("USER") && !user.getRoles().contains("CUSTOMER"));
    }

    private List<Map<String, Object>> readCart(String json) {
        try {
            return objectMapper.readValue(
                    json == null || json.isBlank() ? "[]" : json,
                    new TypeReference<List<Map<String, Object>>>() {});
        } catch (Exception exception) {
            return List.of();
        }
    }
}
