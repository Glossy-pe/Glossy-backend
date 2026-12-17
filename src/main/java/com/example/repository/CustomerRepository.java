package com.example.repository;

import com.example.entity.Customer;
import org.springframework.data.r2dbc.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.data.repository.reactive.ReactiveCrudRepository;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

public interface CustomerRepository extends ReactiveCrudRepository<Customer, Long> {

    @Query("""
        SELECT c.* FROM customer c
        WHERE (:q IS NULL OR :q = ''
               OR LOWER(REPLACE(COALESCE(c.name, ''), ' ', '')) LIKE LOWER(CONCAT('%', REPLACE(:q, ' ', ''), '%'))
               OR LOWER(REPLACE(COALESCE(c.alias, ''), ' ', '')) LIKE LOWER(CONCAT('%', REPLACE(:q, ' ', ''), '%'))
               OR LOWER(REPLACE(COALESCE(c.dni, ''), ' ', '')) LIKE LOWER(CONCAT('%', REPLACE(:q, ' ', ''), '%')))
        ORDER BY c.id DESC
        LIMIT :size OFFSET :offset
    """)
    Flux<Customer> findAllBy(
            @Param("q") String q,
            @Param("size") int size,
            @Param("offset") long offset
    );

    @Query("""
        SELECT COUNT(*) FROM customer c
        WHERE (:q IS NULL OR :q = ''
               OR LOWER(REPLACE(COALESCE(c.name, ''), ' ', '')) LIKE LOWER(CONCAT('%', REPLACE(:q, ' ', ''), '%'))
               OR LOWER(REPLACE(COALESCE(c.alias, ''), ' ', '')) LIKE LOWER(CONCAT('%', REPLACE(:q, ' ', ''), '%'))
               OR LOWER(REPLACE(COALESCE(c.dni, ''), ' ', '')) LIKE LOWER(CONCAT('%', REPLACE(:q, ' ', ''), '%')))
    """)
    Mono<Long> countBy(@Param("q") String q);

    @Query("""
        SELECT c.* FROM customer c
        WHERE (:q IS NULL OR :q = ''
               OR LOWER(REPLACE(COALESCE(c.name, ''), ' ', '')) LIKE LOWER(CONCAT('%', REPLACE(:q, ' ', ''), '%'))
               OR LOWER(REPLACE(COALESCE(c.alias, ''), ' ', '')) LIKE LOWER(CONCAT('%', REPLACE(:q, ' ', ''), '%'))
               OR LOWER(REPLACE(COALESCE(c.dni, ''), ' ', '')) LIKE LOWER(CONCAT('%', REPLACE(:q, ' ', ''), '%')))
        ORDER BY c.name ASC
        LIMIT :limit
    """)
    Flux<Customer> searchByTerm(
            @Param("q") String q,
            @Param("limit") int limit
    );
}
