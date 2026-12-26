package com.example.service.manager.shalom;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.http.HttpStatus;
import org.springframework.r2dbc.core.DatabaseClient;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

import java.io.IOException;
import java.net.URI;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Service
public class ShalomService {

    private static final String BASE_URL = "https://pro.shalom.pe";
    private static final String API_BASE_URL = BASE_URL + "/api/v1";
    private static final String USER_AGENT =
            "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) " +
            "AppleWebKit/537.36 (KHTML, like Gecko) " +
            "Chrome/131.0.0.0 Safari/537.36";

    private static final Pattern CURL_COOKIE_FLAG = Pattern.compile(
            "(?:^|\\s)(?:-b|--cookie)\\s+(?:'([^']+)'|\"([^\"]+)\")",
            Pattern.CASE_INSENSITIVE
    );
    private static final Pattern CURL_COOKIE_HEADER = Pattern.compile(
            "(?:-H|--header)\\s+(?:'cookie:\\s*([^']+)'|\"cookie:\\s*([^\"]+)\")",
            Pattern.CASE_INSENSITIVE
    );

    private final DatabaseClient db;
    private final ObjectMapper objectMapper;
    private final HttpClient httpClient;

    public ShalomService(DatabaseClient db, ObjectMapper objectMapper) {
        this.db = db;
        this.objectMapper = objectMapper;
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(15))
                .followRedirects(HttpClient.Redirect.NORMAL)
                .build();
    }

    public record ShalomCookie(
            String name,
            String value,
            String domain,
            String path,
            Double expires,
            Boolean httpOnly,
            Boolean secure,
            String sameSite
    ) {}

    public record TicketPdfResult(byte[] content, String filename) {}

    private record StoredSession(
            List<ShalomCookie> cookies,
            OffsetDateTime expiresAt,
            OffsetDateTime updatedAt
    ) {}

    // -----------------------------------------------------------------------
    // Public Reactive API
    // -----------------------------------------------------------------------

    public Mono<Map<String, Object>> getSessionStatus() {
        return Mono.fromCallable(this::getSessionStatusSync)
                .subscribeOn(Schedulers.boundedElastic());
    }

    public Mono<Map<String, Object>> saveSession(List<ShalomCookie> cookies, String rawInput) {
        return Mono.fromCallable(() -> {
            List<ShalomCookie> parsed = resolveIncomingCookies(cookies, rawInput);
            if (parsed.isEmpty()) {
                throw new ResponseStatusException(
                        HttpStatus.BAD_REQUEST,
                        "No se encontraron cookies válidas de Shalom. Pega el Copy as cURL, el header Cookie o sincroniza desde la extensión."
                );
            }
            boolean hasSessionCookie = parsed.stream()
                    .anyMatch(c -> "enviashalom_session".equals(c.name()));
            if (!hasSessionCookie) {
                throw new ResponseStatusException(
                        HttpStatus.BAD_REQUEST,
                        "Falta la cookie 'enviashalom_session'. Asegúrate de haber iniciado sesión en pro.shalom.pe."
                );
            }
            persistCookiesSync(parsed);
            return getSessionStatusSync();
        }).subscribeOn(Schedulers.boundedElastic());
    }

    public Mono<Map<String, Object>> clearSession() {
        return db.sql("DELETE FROM shalom_session WHERE id = 1")
                .then()
                .thenReturn(Map.<String, Object>of("cleared", true));
    }

    public Mono<Map<String, Object>> listShipments(
            String fromDate,
            String toDate,
            String scope,
            int page,
            String orderNumber,
            String documentNumber,
            String destination
    ) {
        return Mono.fromCallable(() -> {
            String safeScope = (scope == null || scope.isBlank()) ? "all" : scope.trim().toLowerCase(Locale.ROOT);
            Map<String, String> params = buildFilterParams(fromDate, toDate, page, orderNumber, documentNumber, destination);

            if ("tracking".equals(safeScope)) {
                Map<String, Object> payload = fetchJson("/service-orders/shipments/tracking", params);
                List<Map<String, Object>> items = extractItems(payload);
                items.forEach(it -> it.put("_source", "tracking"));
                return orderedMap(
                        "scope", "tracking",
                        "count", items.size(),
                        "meta", extractMeta(payload),
                        "items", items
                );
            }

            if ("history".equals(safeScope)) {
                Map<String, Object> payload = fetchJson("/service-orders/shipments/history", params);
                List<Map<String, Object>> items = extractItems(payload);
                items.forEach(it -> it.put("_source", "history"));
                return orderedMap(
                        "scope", "history",
                        "count", items.size(),
                        "meta", extractMeta(payload),
                        "items", items
                );
            }

            // scope == "all": combine tracking + history deduplicated by id
            Map<String, Object> trackingPayload = fetchJson("/service-orders/shipments/tracking", params);
            Map<String, Object> historyPayload = fetchJson("/service-orders/shipments/history", params);

            List<Map<String, Object>> trackingItems = extractItems(trackingPayload);
            List<Map<String, Object>> historyItems = extractItems(historyPayload);

            Map<Object, Map<String, Object>> merged = new LinkedHashMap<>();
            for (Map<String, Object> it : trackingItems) {
                it.put("_source", "tracking");
                merged.put(it.get("id"), it);
            }
            for (Map<String, Object> it : historyItems) {
                it.put("_source", "history");
                merged.putIfAbsent(it.get("id"), it);
            }

            List<Map<String, Object>> ordered = new ArrayList<>(merged.values());
            ordered.sort(Comparator.comparing(
                    (Map<String, Object> x) -> {
                        Object d = x.get("shippingDate") != null ? x.get("shippingDate") : x.get("createdAt");
                        return d != null ? String.valueOf(d) : "";
                    }
            ).reversed());

            return orderedMap(
                    "scope", "all",
                    "count", ordered.size(),
                    "meta", orderedMap("tracking", extractMeta(trackingPayload), "history", extractMeta(historyPayload)),
                    "items", ordered
            );
        }).subscribeOn(Schedulers.boundedElastic());
    }

    public Mono<Map<String, Object>> listPendingShipments(int page) {
        return Mono.fromCallable(() -> {
            Map<String, Object> payload = fetchJson(
                    "/service-orders/shipments/pending-approval",
                    Map.of("page", String.valueOf(Math.max(1, page)))
            );
            List<Map<String, Object>> items = extractItems(payload);
            return orderedMap(
                    "count", items.size(),
                    "meta", extractMeta(payload),
                    "items", items
            );
        }).subscribeOn(Schedulers.boundedElastic());
    }

    public Mono<Map<String, Object>> getShipmentDetail(String identifier) {
        return Mono.fromCallable(() -> {
            String needle = identifier == null ? "" : identifier.trim();
            if (needle.isEmpty()) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Identificador de envío vacío.");
            }
            String guidePart = needle.contains("-")
                    ? needle.substring(needle.lastIndexOf('-') + 1)
                    : needle;

            // 1. Direct order_number filter on tracking & history
            for (String[] pair : new String[][]{
                    {"tracking", "/service-orders/shipments/tracking"},
                    {"history", "/service-orders/shipments/history"}
            }) {
                Map<String, Object> payload = fetchJson(pair[1], Map.of("page", "1", "order_number", guidePart));
                for (Map<String, Object> item : extractItems(payload)) {
                    if (matchesIdentifier(item, needle)) {
                        return orderedMap("source", pair[0], "shipment", item);
                    }
                }
            }

            // 2. Fallback scan first page of tracking, pending, history
            for (String[] pair : new String[][]{
                    {"tracking", "/service-orders/shipments/tracking"},
                    {"pending", "/service-orders/shipments/pending-approval"},
                    {"history", "/service-orders/shipments/history"}
            }) {
                Map<String, Object> payload = fetchJson(pair[1], Map.of("page", "1"));
                for (Map<String, Object> item : extractItems(payload)) {
                    if (matchesIdentifier(item, needle)) {
                        return orderedMap("source", pair[0], "shipment", item);
                    }
                }
            }

            throw new ResponseStatusException(
                    HttpStatus.NOT_FOUND,
                    "No se encontró el envío '" + needle + "' en seguimiento, pendientes o historial."
            );
        }).subscribeOn(Schedulers.boundedElastic());
    }

    public Mono<TicketPdfResult> downloadTicketPdf(long oseId) {
        return Mono.fromCallable(() -> {
            String oseStr = String.valueOf(oseId);
            Map<String, Object> tokenPayload = postJson("/ticket-pdf/token", Map.of("ose_id", oseId));

            String token = asString(tokenPayload.get("token"));
            if ((token == null || token.isBlank()) && tokenPayload.get("data") instanceof Map<?, ?> dataMap) {
                token = asString(dataMap.get("token"));
            }
            if (token == null || token.isBlank()) {
                throw new ResponseStatusException(
                        HttpStatus.BAD_GATEWAY,
                        "No se pudo obtener el token del ticket para ose_id=" + oseStr
                );
            }

            String filename = "Ticket_OS_" + oseStr + "_" + LocalDate.now() + ".pdf";
            Map<String, String> query = new LinkedHashMap<>();
            query.put("token", token);
            query.put("inline", "0");
            query.put("filename", filename);

            byte[] pdfBytes = fetchBytes("/ticket-pdf/" + oseStr, query);
            return new TicketPdfResult(pdfBytes, filename);
        }).subscribeOn(Schedulers.boundedElastic());
    }

    // -----------------------------------------------------------------------
    // Internal Session + HTTP Helpers
    // -----------------------------------------------------------------------

    private Map<String, Object> getSessionStatusSync() {
        Optional<StoredSession> storedOpt = loadStoredSessionSync();
        Map<String, Object> base = new LinkedHashMap<>();
        base.put("authenticated", false);
        base.put("exists", storedOpt.isPresent());
        base.put("expiresAt", null);
        base.put("remainingSeconds", null);
        base.put("updatedAt", storedOpt.map(s -> s.updatedAt() != null ? s.updatedAt().toString() : null).orElse(null));
        base.put("user", null);

        if (storedOpt.isEmpty()) {
            return base;
        }

        fillExpirationFields(base, storedOpt.get());

        try {
            Map<String, Object> me = fetchJson("/auth/me", Map.of());
            boolean success = Boolean.TRUE.equals(me.get("success"));
            base.put("authenticated", success);
            if (me.get("data") instanceof Map<?, ?> userData) {
                Map<String, Object> user = new LinkedHashMap<>();
                user.put("id", userData.get("id"));
                user.put("person_id", userData.get("person_id"));
                user.put("name", userData.get("name"));
                user.put("email", userData.get("email"));
                user.put("points", userData.get("points"));
                base.put("user", user);
            }
            // Refresh expiration info after sliding session cookie update
            loadStoredSessionSync().ifPresent(updated -> fillExpirationFields(base, updated));
        } catch (ResponseStatusException ex) {
            if (ex.getStatusCode().value() == 401) {
                base.put("authenticated", false);
            } else {
                throw ex;
            }
        }
        return base;
    }

    private void fillExpirationFields(Map<String, Object> target, StoredSession session) {
        OffsetDateTime exp = session.expiresAt();
        if (exp == null) {
            exp = extractSessionExpiration(session.cookies());
        }
        if (exp != null) {
            long remaining = Math.max(0L, Duration.between(Instant.now(), exp.toInstant()).getSeconds());
            target.put("expiresAt", exp.toString());
            target.put("remainingSeconds", remaining);
        }
        if (session.updatedAt() != null) {
            target.put("updatedAt", session.updatedAt().toString());
        }
    }

    private Map<String, Object> fetchJson(String path, Map<String, String> queryParams) {
        HttpResponse<byte[]> resp = executeRequest("GET", path, queryParams, null, "application/json");
        try {
            return objectMapper.readValue(resp.body(), new TypeReference<>() {});
        } catch (IOException e) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_GATEWAY,
                    "Respuesta inválida de Shalom: " + e.getMessage()
            );
        }
    }

    private Map<String, Object> postJson(String path, Object body) {
        try {
            String json = objectMapper.writeValueAsString(body);
            HttpResponse<byte[]> resp = executeRequest("POST", path, Map.of(), json, "application/json");
            return objectMapper.readValue(resp.body(), new TypeReference<>() {});
        } catch (IOException e) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_GATEWAY,
                    "Error serializando/leyendo respuesta de Shalom: " + e.getMessage()
            );
        }
    }

    private byte[] fetchBytes(String path, Map<String, String> queryParams) {
        HttpResponse<byte[]> resp = executeRequest("GET", path, queryParams, null, "application/pdf, */*");
        return resp.body();
    }

    private HttpResponse<byte[]> executeRequest(
            String method,
            String path,
            Map<String, String> queryParams,
            String jsonBody,
            String acceptHeader
    ) {
        StoredSession session = loadStoredSessionSync()
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.UNAUTHORIZED,
                        "No hay sesión de Shalom guardada. Haz clic en 'Actualizar sesión' o sincroniza desde la extensión."
                ));

        List<ShalomCookie> cookies = session.cookies();
        if (cookies.isEmpty()) {
            throw new ResponseStatusException(
                    HttpStatus.UNAUTHORIZED,
                    "La sesión de Shalom está vacía. Vuelve a sincronizarla."
            );
        }

        String uriStr = buildUri(API_BASE_URL + path, queryParams);
        HttpRequest.Builder reqBuilder = HttpRequest.newBuilder()
                .uri(URI.create(uriStr))
                .timeout(Duration.ofSeconds(30))
                .header("Accept", acceptHeader)
                .header("X-Requested-With", "XMLHttpRequest")
                .header("Origin", BASE_URL)
                .header("Referer", BASE_URL + "/")
                .header("User-Agent", USER_AGENT)
                .header("Cookie", buildCookieHeader(cookies));

        String xsrf = findLatestCookieValue(cookies, "XSRF-TOKEN");
        if (xsrf != null && !xsrf.isBlank()) {
            try {
                reqBuilder.header("X-XSRF-TOKEN", URLDecoder.decode(xsrf, StandardCharsets.UTF_8));
            } catch (IllegalArgumentException ignored) {
                reqBuilder.header("X-XSRF-TOKEN", xsrf);
            }
        }

        if ("POST".equalsIgnoreCase(method)) {
            reqBuilder.header("Content-Type", "application/json");
            reqBuilder.POST(HttpRequest.BodyPublishers.ofString(jsonBody != null ? jsonBody : "{}"));
        } else {
            reqBuilder.GET();
        }

        HttpResponse<byte[]> response;
        try {
            response = httpClient.send(reqBuilder.build(), HttpResponse.BodyHandlers.ofByteArray());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "Solicitud a Shalom interrumpida.");
        } catch (IOException e) {
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "No se pudo conectar con pro.shalom.pe: " + e.getMessage());
        }

        // Persist updated Set-Cookie headers (sliding session)
        List<String> setCookies = response.headers().allValues("set-cookie");
        if (!setCookies.isEmpty()) {
            List<ShalomCookie> merged = mergeSetCookies(cookies, setCookies);
            persistCookiesSync(merged);
        }

        int status = response.statusCode();
        if (status == 401 || status == 419) {
            throw new ResponseStatusException(
                    HttpStatus.UNAUTHORIZED,
                    "Sesión de Shalom expirada o no autenticada. Vuelve a sincronizar la sesión."
            );
        }
        if (status >= 400) {
            String snippet = new String(response.body(), StandardCharsets.UTF_8);
            if (snippet.length() > 300) {
                snippet = snippet.substring(0, 300);
            }
            throw new ResponseStatusException(
                    HttpStatus.BAD_GATEWAY,
                    "Error del backend Shalom (HTTP " + status + "): " + snippet
            );
        }

        return response;
    }

    // -----------------------------------------------------------------------
    // Cookie Parsing & Persistence
    // -----------------------------------------------------------------------

    private Optional<StoredSession> loadStoredSessionSync() {
        return Optional.ofNullable(
                db.sql("SELECT cookies_json, expires_at, updated_at FROM shalom_session WHERE id = 1")
                        .map((row, meta) -> {
                            String json = row.get("cookies_json", String.class);
                            OffsetDateTime expiresAt = row.get("expires_at", OffsetDateTime.class);
                            OffsetDateTime updatedAt = row.get("updated_at", OffsetDateTime.class);
                            List<ShalomCookie> cookies = parseStoredCookies(json);
                            return new StoredSession(cookies, expiresAt, updatedAt);
                        })
                        .one()
                        .block()
        );
    }

    private void persistCookiesSync(List<ShalomCookie> cookies) {
        String json;
        try {
            json = objectMapper.writeValueAsString(cookies);
        } catch (IOException e) {
            throw new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR, "Error guardando cookies: " + e.getMessage());
        }
        OffsetDateTime expiresAt = extractSessionExpiration(cookies);

        DatabaseClient.GenericExecuteSpec spec = db.sql("""
                INSERT INTO shalom_session (id, cookies_json, expires_at, updated_at)
                VALUES (1, :cookiesJson, :expiresAt, NOW())
                ON CONFLICT (id) DO UPDATE
                SET cookies_json = EXCLUDED.cookies_json,
                    expires_at = EXCLUDED.expires_at,
                    updated_at = NOW()
                """)
                .bind("cookiesJson", json);

        if (expiresAt != null) {
            spec = spec.bind("expiresAt", expiresAt);
        } else {
            spec = spec.bindNull("expiresAt", OffsetDateTime.class);
        }

        spec.then().block();
    }

    private List<ShalomCookie> parseStoredCookies(String json) {
        if (json == null || json.isBlank()) {
            return List.of();
        }
        try {
            return objectMapper.readValue(json, new TypeReference<>() {});
        } catch (IOException e) {
            return List.of();
        }
    }

    private List<ShalomCookie> resolveIncomingCookies(List<ShalomCookie> cookies, String rawInput) {
        if (cookies != null && !cookies.isEmpty()) {
            return normalizeCookieList(cookies);
        }
        if (rawInput == null || rawInput.isBlank()) {
            return List.of();
        }
        String trimmed = rawInput.trim();

        // 1. JSON format (session.json or cookie array)
        if (trimmed.startsWith("{") || trimmed.startsWith("[")) {
            try {
                JsonNode node = objectMapper.readTree(trimmed);
                JsonNode arr = node.isArray() ? node : node.get("cookies");
                if (arr != null && arr.isArray()) {
                    List<ShalomCookie> list = new ArrayList<>();
                    for (JsonNode c : arr) {
                        String name = c.path("name").asText("").trim();
                        String value = c.path("value").asText("").trim();
                        String domain = c.path("domain").asText("pro.shalom.pe");
                        if (name.isEmpty() || !domain.contains("shalom.pe")) continue;
                        Double expires = null;
                        if (c.has("expires") && c.get("expires").isNumber()) {
                            expires = c.get("expires").asDouble();
                        } else if (c.has("expirationDate") && c.get("expirationDate").isNumber()) {
                            expires = c.get("expirationDate").asDouble();
                        }
                        list.add(new ShalomCookie(
                                name,
                                value,
                                domain,
                                c.path("path").asText("/"),
                                expires,
                                c.path("httpOnly").asBoolean("enviashalom_session".equals(name)),
                                c.path("secure").asBoolean(true),
                                c.path("sameSite").asText("Lax")
                        ));
                    }
                    return normalizeCookieList(list);
                }
            } catch (IOException ignored) {
                // Fall through to cURL/header parsing
            }
        }

        // 2. cURL command (-b '...' or -H 'cookie: ...')
        String cookieString = null;
        Matcher flagMatcher = CURL_COOKIE_FLAG.matcher(trimmed);
        if (flagMatcher.find()) {
            cookieString = flagMatcher.group(1) != null ? flagMatcher.group(1) : flagMatcher.group(2);
        }
        if (cookieString == null) {
            Matcher headerMatcher = CURL_COOKIE_HEADER.matcher(trimmed);
            if (headerMatcher.find()) {
                cookieString = headerMatcher.group(1) != null ? headerMatcher.group(1) : headerMatcher.group(2);
            }
        }

        // 3. Raw Cookie header or semicolon-separated string
        if (cookieString == null) {
            cookieString = trimmed.replaceFirst("(?i)^cookie:\\s*", "").trim();
        }

        List<ShalomCookie> parsed = new ArrayList<>();
        for (String pair : cookieString.split(";")) {
            String part = pair.trim();
            int eq = part.indexOf('=');
            if (eq <= 0) continue;
            String name = part.substring(0, eq).trim();
            String value = part.substring(eq + 1).trim();
            if (name.isEmpty()) continue;
            parsed.add(new ShalomCookie(
                    name,
                    value,
                    "pro.shalom.pe",
                    "/",
                    null,
                    "enviashalom_session".equals(name),
                    true,
                    "Lax"
            ));
        }
        return normalizeCookieList(parsed);
    }

    private List<ShalomCookie> normalizeCookieList(List<ShalomCookie> raw) {
        Map<String, ShalomCookie> byName = new LinkedHashMap<>();
        for (ShalomCookie c : raw) {
            if (c == null || c.name() == null || c.name().isBlank()) continue;
            String domain = (c.domain() == null || c.domain().isBlank()) ? "pro.shalom.pe" : c.domain();
            if (!domain.contains("shalom.pe")) continue;
            byName.put(c.name(), new ShalomCookie(
                    c.name().trim(),
                    c.value() != null ? c.value() : "",
                    domain,
                    (c.path() == null || c.path().isBlank()) ? "/" : c.path(),
                    c.expires(),
                    c.httpOnly() != null ? c.httpOnly() : "enviashalom_session".equals(c.name()),
                    c.secure() != null ? c.secure() : true,
                    (c.sameSite() == null || c.sameSite().isBlank()) ? "Lax" : c.sameSite()
            ));
        }
        return new ArrayList<>(byName.values());
    }

    private List<ShalomCookie> mergeSetCookies(List<ShalomCookie> existing, List<String> setCookieHeaders) {
        Map<String, ShalomCookie> map = new LinkedHashMap<>();
        for (ShalomCookie c : existing) {
            map.put(c.name(), c);
        }

        for (String header : setCookieHeaders) {
            if (header == null || header.isBlank()) continue;
            String[] parts = header.split(";");
            if (parts.length == 0) continue;
            int eq = parts[0].indexOf('=');
            if (eq <= 0) continue;

            String name = parts[0].substring(0, eq).trim();
            String value = parts[0].substring(eq + 1).trim();
            ShalomCookie prev = map.get(name);

            String domain = prev != null ? prev.domain() : "pro.shalom.pe";
            String path = prev != null ? prev.path() : "/";
            Double expires = prev != null ? prev.expires() : null;
            Boolean httpOnly = prev != null ? prev.httpOnly() : "enviashalom_session".equals(name);
            Boolean secure = prev != null ? prev.secure() : true;
            String sameSite = prev != null ? prev.sameSite() : "Lax";

            for (int i = 1; i < parts.length; i++) {
                String attr = parts[i].trim();
                int aeq = attr.indexOf('=');
                String attrName = (aeq > 0 ? attr.substring(0, aeq) : attr).trim().toLowerCase(Locale.ROOT);
                String attrVal = aeq > 0 ? attr.substring(aeq + 1).trim() : "";

                switch (attrName) {
                    case "domain" -> {
                        if (!attrVal.isBlank()) domain = attrVal;
                    }
                    case "path" -> {
                        if (!attrVal.isBlank()) path = attrVal;
                    }
                    case "max-age" -> {
                        try {
                            long maxAge = Long.parseLong(attrVal);
                            expires = (double) (Instant.now().getEpochSecond() + maxAge);
                        } catch (NumberFormatException ignored) {}
                    }
                    case "expires" -> {
                        try {
                            ZonedDateTime zdt = ZonedDateTime.parse(attrVal, DateTimeFormatter.RFC_1123_DATE_TIME);
                            expires = (double) zdt.toEpochSecond();
                        } catch (Exception ignored) {}
                    }
                    case "httponly" -> httpOnly = true;
                    case "secure" -> secure = true;
                    case "samesite" -> {
                        if (!attrVal.isBlank()) sameSite = attrVal;
                    }
                    default -> {}
                }
            }

            if (domain.contains("shalom.pe")) {
                map.put(name, new ShalomCookie(name, value, domain, path, expires, httpOnly, secure, sameSite));
            }
        }
        return new ArrayList<>(map.values());
    }

    private static OffsetDateTime extractSessionExpiration(List<ShalomCookie> cookies) {
        for (ShalomCookie c : cookies) {
            if ("enviashalom_session".equals(c.name()) && c.expires() != null && c.expires() > 0) {
                return Instant.ofEpochSecond(c.expires().longValue()).atOffset(ZoneOffset.UTC);
            }
        }
        return null;
    }

    private static String buildCookieHeader(List<ShalomCookie> cookies) {
        StringBuilder sb = new StringBuilder();
        for (ShalomCookie c : cookies) {
            if (sb.length() > 0) sb.append("; ");
            sb.append(c.name()).append('=').append(c.value());
        }
        return sb.toString();
    }

    private static String findLatestCookieValue(List<ShalomCookie> cookies, String name) {
        String value = null;
        for (ShalomCookie c : cookies) {
            if (name.equals(c.name())) {
                value = c.value();
            }
        }
        return value;
    }

    private static String buildUri(String base, Map<String, String> params) {
        if (params == null || params.isEmpty()) return base;
        StringBuilder sb = new StringBuilder(base).append('?');
        boolean first = true;
        for (Map.Entry<String, String> e : params.entrySet()) {
            if (e.getValue() == null || e.getValue().isBlank()) continue;
            if (!first) sb.append('&');
            first = false;
            sb.append(URLEncoder.encode(e.getKey(), StandardCharsets.UTF_8))
              .append('=')
              .append(URLEncoder.encode(e.getValue(), StandardCharsets.UTF_8));
        }
        return first ? base : sb.toString();
    }

    private static Map<String, String> buildFilterParams(
            String fromDate,
            String toDate,
            int page,
            String orderNumber,
            String documentNumber,
            String destination
    ) {
        Map<String, String> params = new LinkedHashMap<>();
        params.put("page", String.valueOf(Math.max(1, page)));
        if (fromDate != null && !fromDate.isBlank()) params.put("from_date", fromDate.trim());
        if (toDate != null && !toDate.isBlank()) params.put("to_date", toDate.trim());
        if (orderNumber != null && !orderNumber.isBlank()) params.put("order_number", orderNumber.trim());
        if (documentNumber != null && !documentNumber.isBlank()) params.put("document_number", documentNumber.trim());
        if (destination != null && !destination.isBlank()) params.put("destination", destination.trim());
        return params;
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> extractItems(Map<String, Object> payload) {
        Map<String, Object> inner = extractInnerData(payload);
        Object itemsObj = inner.get("items");
        if (itemsObj instanceof List<?> list) {
            List<Map<String, Object>> result = new ArrayList<>();
            for (Object o : list) {
                if (o instanceof Map<?, ?> m) {
                    result.add(new LinkedHashMap<>((Map<String, Object>) m));
                }
            }
            return result;
        }
        return new ArrayList<>();
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> extractMeta(Map<String, Object> payload) {
        Map<String, Object> inner = extractInnerData(payload);
        Object metaObj = inner.get("meta");
        if (metaObj instanceof Map<?, ?> m) {
            return new LinkedHashMap<>((Map<String, Object>) m);
        }
        return new LinkedHashMap<>();
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> extractInnerData(Map<String, Object> payload) {
        if (payload == null) return Map.of();
        Object outerData = payload.get("data");
        if (outerData instanceof Map<?, ?> outerMap) {
            Object innerData = outerMap.get("data");
            if (innerData instanceof Map<?, ?> innerMap) {
                return (Map<String, Object>) innerMap;
            }
        }
        return Map.of();
    }

    private static boolean matchesIdentifier(Map<String, Object> item, String needle) {
        String id = asString(item.get("id"));
        String oseId = asString(item.get("serviceOrderIdEmpresarial"));
        String series = asString(item.get("series"));
        String guide = asString(item.get("guideNumber"));
        String fullGuide = (series != null && !series.isEmpty() && guide != null && !guide.isEmpty())
                ? series + "-" + guide
                : (guide != null ? guide : "");
        return needle.equals(id) || needle.equals(oseId) || needle.equals(guide) || needle.equals(fullGuide);
    }

    private static String asString(Object value) {
        return value == null ? null : String.valueOf(value);
    }

    private static Map<String, Object> orderedMap(Object... kv) {
        Map<String, Object> map = new LinkedHashMap<>();
        for (int i = 0; i + 1 < kv.length; i += 2) {
            map.put(String.valueOf(kv[i]), kv[i + 1]);
        }
        return map;
    }
}
