package com.example.service.manager.presence;

import com.example.dto.manager.response.presence.PresenceLiveResponse;
import com.example.repository.PresenceSnapshotRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Mono;

import java.time.Instant;
import java.time.temporal.ChronoUnit;

@Component
@RequiredArgsConstructor
@Slf4j
public class PresenceSnapshotJob {

    private final PresenceService presenceService;
    private final PresenceSnapshotRepository repository;

    @Scheduled(fixedRate = 60_000)
    public void snapshot() {
        PresenceLiveResponse live = presenceService.live();
        Instant ts = Instant.now().truncatedTo(ChronoUnit.MINUTES);
        repository.save(ts, live.total(), live.byPath())
                .doOnError(e -> log.warn("No se pudo guardar el snapshot de presencia", e))
                .onErrorResume(e -> Mono.empty())
                .subscribe();
    }

    @Scheduled(cron = "0 0 3 * * *", zone = "America/Lima")
    public void purgeOld() {
        repository.deleteOlderThan(Instant.now().minus(90, ChronoUnit.DAYS))
                .doOnNext(n -> log.info("Presencia: {} snapshots antiguos eliminados", n))
                .onErrorResume(e -> Mono.empty())
                .subscribe();
    }
}