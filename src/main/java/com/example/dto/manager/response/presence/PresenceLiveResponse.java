package com.example.dto.manager.response.presence;

import java.time.Instant;
import java.util.Map;

public record PresenceLiveResponse(Instant ts, int total, Map<String, Long> byPath) {}