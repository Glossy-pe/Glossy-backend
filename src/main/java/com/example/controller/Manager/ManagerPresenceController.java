package com.example.controller.Manager;
import com.example.dto.manager.request.presence.PresenceHistoryPoint;
import com.example.dto.manager.request.presence.PresenceTopPage;
import com.example.dto.manager.response.presence.PresenceLiveResponse;
import com.example.repository.PresenceSnapshotRepository;
import com.example.service.manager.presence.PresenceService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.time.Instant;
import java.time.temporal.ChronoUnit;

@RestController
@RequestMapping("/manager/presence")
@RequiredArgsConstructor
public class ManagerPresenceController {

    private final PresenceService presenceService;
    private final PresenceSnapshotRepository repository;

    @GetMapping("/live")
    public Mono<PresenceLiveResponse> live() {
        return Mono.just(presenceService.live());
    }

    @GetMapping("/history")
    public Flux<PresenceHistoryPoint> history(
            @RequestParam(required = false) Instant from,
            @RequestParam(required = false) Instant to,
            @RequestParam(defaultValue = "hour") String unit) {
        Instant end = to != null ? to : Instant.now();
        Instant start = from != null ? from : end.minus(1, ChronoUnit.DAYS);
        return repository.history(start, end, unit);
    }

    @GetMapping("/top-pages")
    public Flux<PresenceTopPage> topPages(
            @RequestParam(required = false) Instant from,
            @RequestParam(required = false) Instant to,
            @RequestParam(defaultValue = "10") int limit) {
        Instant end = to != null ? to : Instant.now();
        Instant start = from != null ? from : end.minus(1, ChronoUnit.DAYS);
        return repository.topPages(start, end, Math.min(limit, 50));
    }
}