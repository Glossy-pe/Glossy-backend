package com.example.repository;

import com.example.entity.OrderPaymentProof;
import org.springframework.data.repository.reactive.ReactiveCrudRepository;
import reactor.core.publisher.Flux;

import java.time.LocalDateTime;

public interface OrderPaymentProofRepository extends ReactiveCrudRepository<OrderPaymentProof, Long> {

    Flux<OrderPaymentProof> findByOrderIdOrderByCreatedAtDesc(Long orderId);

    Flux<OrderPaymentProof> findByCreatedAtBetweenOrderByCreatedAtDescIdDesc(LocalDateTime from,
                                                                             LocalDateTime to);
}