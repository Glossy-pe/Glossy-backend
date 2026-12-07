package com.example.controller.guest;

import com.example.dto.manager.response.payment.ManagerPaymentProofResponse;
import com.example.service.payment.ManagerPaymentProofService;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Flux;

import java.time.LocalDateTime;

@RestController
@RequestMapping("/public/payment-proofs")
@RequiredArgsConstructor
public class PublicPaymentProofController {

    private final ManagerPaymentProofService service;

    // GET /public/payment-proofs?from=2026-12-06T00:00&to=2026-12-07T16:00
    @GetMapping
    public Flux<ManagerPaymentProofResponse> byRange(
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) LocalDateTime from,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) LocalDateTime to) {
        return service.getByRange(from, to);
    }
}
