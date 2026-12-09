package com.example.service.manager.presence;

import com.example.dto.manager.response.presence.PresenceLiveResponse;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;

@Service
public class PresenceService {

    private static final Duration TTL = Duration.ofSeconds(90); // ping cada 30 s
    private static final int MAX_TRACKED = 50_000;               // protección de memoria
    private static final int MAX_PATH_LENGTH = 200;

    private record Session(String path, Instant lastSeen) {}

    private final Map<String, Session> sessions = new ConcurrentHashMap<>();

    public void ping(String visitorId, String rawPath) {
        if (visitorId == null || visitorId.isBlank() || visitorId.length() > 64) return;
        if (sessions.size() >= MAX_TRACKED && !sessions.containsKey(visitorId)) return;

        sessions.put(visitorId, new Session(normalize(rawPath), Instant.now()));
    }

    public void leave(String visitorId) {
        if (visitorId != null) sessions.remove(visitorId);
    }

    public PresenceLiveResponse live() {
        Instant limit = Instant.now().minus(TTL);
        Map<String, Long> byPath = sessions.values().stream()
                .filter(s -> s.lastSeen().isAfter(limit))
                .collect(Collectors.groupingBy(Session::path, Collectors.counting()));
        int total = byPath.values().stream().mapToInt(Long::intValue).sum();
        return new PresenceLiveResponse(Instant.now(), total, byPath);
    }

    @Scheduled(fixedRate = 60_000)
    void cleanup() {
        Instant limit = Instant.now().minus(TTL);
        sessions.values().removeIf(s -> s.lastSeen().isBefore(limit));
    }

    private String normalize(String raw) {
        if (raw == null || raw.isBlank()) return "/";
        String p = raw.split("[?#]")[0];
        if (!p.startsWith("/")) p = "/" + p;
        return p.length() > MAX_PATH_LENGTH ? p.substring(0, MAX_PATH_LENGTH) : p;
    }
}