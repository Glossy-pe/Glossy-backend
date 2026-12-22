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
               OR LOWER(REPLACE(COALESCE(c.dni, ''), ' ', '')) LIKE LOWER(CONCAT('%', REPLACE(:q, ' ', ''), '%'))
               OR LOWER(COALESCE(c.guest_account_email, '')) LIKE LOWER(CONCAT('%', :q, '%'))
               OR LOWER(COALESCE(c.guest_account_username, '')) LIKE LOWER(CONCAT('%', :q, '%')))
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
               OR LOWER(REPLACE(COALESCE(c.dni, ''), ' ', '')) LIKE LOWER(CONCAT('%', REPLACE(:q, ' ', ''), '%'))
               OR LOWER(COALESCE(c.guest_account_email, '')) LIKE LOWER(CONCAT('%', :q, '%'))
               OR LOWER(COALESCE(c.guest_account_username, '')) LIKE LOWER(CONCAT('%', :q, '%')))
    """)
    Mono<Long> countBy(@Param("q") String q);

    @Query("""
        SELECT c.* FROM customer c
        WHERE (:q IS NULL OR :q = ''
               OR LOWER(REPLACE(COALESCE(c.name, ''), ' ', '')) LIKE LOWER(CONCAT('%', REPLACE(:q, ' ', ''), '%'))
               OR LOWER(REPLACE(COALESCE(c.alias, ''), ' ', '')) LIKE LOWER(CONCAT('%', REPLACE(:q, ' ', ''), '%'))
               OR LOWER(REPLACE(COALESCE(c.dni, ''), ' ', '')) LIKE LOWER(CONCAT('%', REPLACE(:q, ' ', ''), '%'))
               OR LOWER(COALESCE(c.guest_account_email, '')) LIKE LOWER(CONCAT('%', :q, '%'))
               OR LOWER(COALESCE(c.guest_account_username, '')) LIKE LOWER(CONCAT('%', :q, '%')))
        ORDER BY c.name ASC
        LIMIT :limit
    """)
    Flux<Customer> searchByTerm(
            @Param("q") String q,
            @Param("limit") int limit
    );

    @Query("""
        SELECT c.* FROM customer c
        WHERE (:username IS NOT NULL AND :username <> '' AND LOWER(c.guest_account_username) = LOWER(:username))
           OR (:email IS NOT NULL AND :email <> '' AND LOWER(c.guest_account_email) = LOWER(:email))
        ORDER BY c.id ASC
    """)
    Flux<Customer> findByGuestAccount(
            @Param("username") String username,
            @Param("email") String email
    );

    @Query("""
        SELECT c.* FROM customer c
        WHERE LOWER(c.guest_account_username) = LOWER(:username)
        LIMIT 1
    """)
    Mono<Customer> findFirstByGuestAccountUsername(@Param("username") String username);
}
