package com.example.repository;

import com.example.entity.OrderStatus;
import org.springframework.data.repository.reactive.ReactiveCrudRepository;
import reactor.core.publisher.Mono;

public interface OrderStatusRepository extends ReactiveCrudRepository<OrderStatus, Long> {
    Mono<OrderStatus> findByCode(String code);
}
