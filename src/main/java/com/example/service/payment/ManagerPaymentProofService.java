package com.example.service.payment;

import com.example.dto.manager.response.payment.ManagerPaymentProofResponse;
import com.example.entity.OrderPaymentProof;
import com.example.exception.ResourceNotFoundException;
import com.example.repository.OrderPaymentProofRepository;
import com.example.repository.OrderRepository;
import com.example.service.manager.images.CloudflareStorageService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.codec.multipart.FilePart;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.time.Duration;
import java.time.LocalDateTime;
import java.time.ZoneId;

@Service
public class ManagerPaymentProofService {

    private static final ZoneId LIMA = ZoneId.of("America/Lima");
    private static final long MAX_DIAS_RANGO = 31;

    @Autowired
    private OrderPaymentProofRepository proofRepository;
    @Autowired private OrderRepository orderRepository;   // ajusta al nombre real
    @Autowired private CloudflareStorageService cloudflareStorageService;

    public Flux<ManagerPaymentProofResponse> getByOrder(Long orderId) {
        return proofRepository.findByOrderIdOrderByCreatedAtDesc(orderId).map(this::toResponse);
    }

    /**
     * Comprobantes subidos en [from, to]. Las fechas llegan en hora de Lima
     * y se convierten a la zona del servidor, que es la que usa createdAt al guardar.
     */
    public Flux<ManagerPaymentProofResponse> getByRange(LocalDateTime from, LocalDateTime to) {
        if (!from.isBefore(to)) {
            return Flux.error(new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "'from' debe ser anterior a 'to'"));
        }
        if (Duration.between(from, to).toDays() > MAX_DIAS_RANGO) {
            return Flux.error(new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "El rango máximo es de " + MAX_DIAS_RANGO + " días"));
        }
        return proofRepository
                .findByCreatedAtBetweenOrderByCreatedAtDescIdDesc(limaAServidor(from), limaAServidor(to))
                .map(this::toResponse);
    }

    public Flux<ManagerPaymentProofResponse> create(Long orderId, Flux<FilePart> files) {
        return orderRepository.existsById(orderId)
                .flatMapMany(exists -> exists
                        ? files
                        : Flux.<FilePart>error(new ResourceNotFoundException("Orden no encontrada: " + orderId)))
                .filter(f -> f.headers().getContentType() != null
                        && f.headers().getContentType().toString().startsWith("image/"))
                .concatMap(file -> cloudflareStorageService.upload(file, "payment-proofs/" + orderId))
                .concatMap(url -> {
                    OrderPaymentProof p = new OrderPaymentProof();
                    p.setOrderId(orderId);
                    p.setUrl(url);
                    p.setCreatedAt(LocalDateTime.now());
                    return proofRepository.save(p);
                })
                .map(this::toResponse);
    }

    public Mono<Void> delete(Long orderId, Long proofId) {
        return proofRepository.findById(proofId)
                .filter(p -> p.getOrderId().equals(orderId))
                .switchIfEmpty(Mono.error(new ResourceNotFoundException("Comprobante no encontrado: " + proofId)))
                .flatMap(p -> cloudflareStorageService.delete(p.getUrl())
                        .then(proofRepository.deleteById(p.getId())));
    }

    private LocalDateTime limaAServidor(LocalDateTime lima) {
        return lima.atZone(LIMA).withZoneSameInstant(ZoneId.systemDefault()).toLocalDateTime();
    }

    private ManagerPaymentProofResponse toResponse(OrderPaymentProof p) {
        return new ManagerPaymentProofResponse(
                p.getId(), p.getOrderId(), p.getUrl(), p.getNote(), p.getCreatedAt());
    }


}