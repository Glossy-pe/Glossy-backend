package com.example.repository;

import com.example.dto.manager.request.presence.PresenceHistoryPoint;
import com.example.dto.manager.request.presence.PresenceTopPage;
import lombok.RequiredArgsConstructor;
import org.springframework.r2dbc.core.DatabaseClient;
import org.springframework.stereotype.Repository;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.time.Instant;
import java.util.Map;
import java.util.Set;

@Repository
@RequiredArgsConstructor
public class PresenceSnapshotRepository {

    private static final Set<String> UNITS = Set.of("minute", "hour", "day");

    private final DatabaseClient db;


    public Mono<Void> save(Instant ts, int total, Map<String, Long> byPath) {
        Mono<Void> insertSnapshot = db.sql("INSERT INTO presence_snapshot (ts, total) VALUES (:ts, :total) ON CONFLICT DO NOTHING")
                .bind("ts", ts).bind("total", total)
                .fetch().rowsUpdated().then();

        Mono<Void> insertPaths = Flux.fromIterable(byPath.entrySet())
                .sort((a, b) -> Long.compare(b.getValue(), a.getValue()))
                .take(50) // solo las 50 URLs con más gente por snapshot
                .concatMap(e -> db.sql("INSERT INTO presence_snapshot_path (ts, path, users) VALUES (:ts, :path, :users) ON CONFLICT DO NOTHING")
                        .bind("ts", ts).bind("path", e.getKey()).bind("users", e.getValue().intValue())
                        .fetch().rowsUpdated())
                .then();

        return insertSnapshot.then(insertPaths);
    }

    public Flux<PresenceHistoryPoint> history(Instant from, Instant to, String unit) {
        String u = UNITS.contains(unit) ? unit : "hour"; // lista blanca, se concatena de forma segura
        return db.sql("""
                SELECT date_trunc('%s', ts) AS bucket, max(total) AS peak, round(avg(total)) AS avg
                FROM presence_snapshot
                WHERE ts BETWEEN :from AND :to
                GROUP BY bucket ORDER BY bucket
                """.formatted(u))
                .bind("from", from).bind("to", to)
                .map((row, md) -> new PresenceHistoryPoint(
                        row.get("bucket", Instant.class),
                        row.get("peak", Integer.class),
                        row.get("avg", Number.class).intValue()))
                .all();
    }

    public Flux<PresenceTopPage> topPages(Instant from, Instant to, int limit) {
        return db.sql("""
                SELECT path, round(avg(users)) AS avg_users, max(users) AS peak_users
                FROM presence_snapshot_path
                WHERE ts BETWEEN :from AND :to
                GROUP BY path ORDER BY sum(users) DESC LIMIT :limit
                """)
                .bind("from", from).bind("to", to).bind("limit", limit)
                .map((row, md) -> new PresenceTopPage(
                        row.get("path", String.class),
                        row.get("avg_users", Number.class).intValue(),
                        row.get("peak_users", Integer.class)))
                .all();
    }

    public Mono<Long> deleteOlderThan(Instant limit) {
        return db.sql("DELETE FROM presence_snapshot WHERE ts < :limit")
                .bind("limit", limit).fetch().rowsUpdated();
    }
}