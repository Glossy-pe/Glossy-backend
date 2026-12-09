package com.example.dto.manager.request.presence;

import java.time.Instant;

public record PresenceHistoryPoint(Instant bucket, int peak, int avg) {}