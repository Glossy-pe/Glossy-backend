package com.example.service.manager.box_presentation;
import com.example.dto.manager.request.box_presentation.ManagerBoxPresentationRequest;
import com.example.dto.manager.response.box_presentation.ManagerBoxPresentationResponse;
import com.example.entity.BoxPresentation;
import com.example.exception.ResourceNotFoundException;
import com.example.repository.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.r2dbc.core.DatabaseClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import reactor.core.publisher.Mono;
import java.math.BigDecimal;
import java.math.RoundingMode;

@Service
public class ManagerBoxPresentationService {

    @Autowired private BoxPresentationRepository boxPresentationRepository;
    @Autowired private ProductRepository productRepository;
    @Autowired private VariantRepository variantRepository;
    @Autowired private DatabaseClient database;

    public Mono<ManagerBoxPresentationResponse> getByProductId(Long productId) {
        return boxPresentationRepository.findByProductId(productId)
                .switchIfEmpty(Mono.error(new ResourceNotFoundException(
                        "El producto " + productId + " no tiene Presentación BOX")))
                .flatMap(this::toResponse);
    }

    @Transactional
    public Mono<ManagerBoxPresentationResponse> save(Long productId, ManagerBoxPresentationRequest r) {
        return Mono.defer(() -> {
                    if (r.getTotalUnits() == null || r.getTotalUnits() < 1)
                        throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "totalUnits debe ser mayor a 0");
                    return productRepository.existsById(productId);
                })
                .flatMap(exists -> exists
                        ? boxPresentationRepository.findByProductId(productId)
                        .defaultIfEmpty(newPresentation(productId))
                        : Mono.<BoxPresentation>error(new ResourceNotFoundException(
                        "Product not found with id: " + productId)))
                .flatMap(p -> {
                    if (r.getCostPerBox() != null && r.getCostPerBox().signum() < 0)
                        throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "costPerBox debe ser 0 o mayor");
                    boolean costOrUnitsChanged = (r.getCostPerBox() != null
                            && (p.getCostPerBox() == null || p.getCostPerBox().compareTo(r.getCostPerBox()) != 0))
                            || !java.util.Objects.equals(p.getTotalUnits(), r.getTotalUnits());
                    p.setTotalUnits(r.getTotalUnits());
                    String mode = r.getBoxMode();
                    if (mode != null && !mode.isBlank()) {
                        if (!mode.equals("MIXED_TONES") && !mode.equals("SINGLE_TONE"))
                            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "boxMode no es válido");
                        p.setBoxMode(mode);
                    } else if (p.getBoxMode() == null) {
                        p.setBoxMode("MIXED_TONES");
                    }
                    if (r.getCostPerBox() != null)
                        p.setCostPerBox(r.getCostPerBox());
                    return boxPresentationRepository.save(p)
                            .flatMap(saved -> {
                                Mono<Void> updateCosts = (!costOrUnitsChanged || saved.getCostPerBox() == null || saved.getTotalUnits() == null || saved.getTotalUnits() <= 0)
                                        ? Mono.empty()
                                        : variantRepository.findByProductId(saved.getProductId())
                                                .filter(variant -> !Boolean.TRUE.equals(variant.getDeleted()))
                                                .concatMap(variant -> {
                                                    BigDecimal unitCost = saved.getCostPerBox()
                                                            .divide(BigDecimal.valueOf(saved.getTotalUnits()), 4, RoundingMode.HALF_UP);
                                                    variant.setCost(unitCost);
                                                    return variantRepository.save(variant);
                                                })
                                                .then();
                                Mono<Void> resetHistoryMono = Boolean.TRUE.equals(r.getResetHistory())
                                        ? database.sql("DELETE FROM variant_stock_batch WHERE product_id = :productId")
                                                .bind("productId", saved.getProductId())
                                                .fetch().rowsUpdated().then()
                                        : Mono.empty();
                                return updateCosts.then(resetHistoryMono).thenReturn(saved);
                            });
                })
                .flatMap(this::toResponse);
    }

    private BoxPresentation newPresentation(Long productId) {
        BoxPresentation p = new BoxPresentation();
        p.setProductId(productId);
        return p;
    }

    private Mono<ManagerBoxPresentationResponse> toResponse(BoxPresentation p) {
        return variantRepository.findByProductId(p.getProductId())
                .filter(v -> !Boolean.TRUE.equals(v.getDeleted()))
                .count()
                .map(count -> {
                    int n = count.intValue();
                    String mode = p.getBoxMode() == null ? "MIXED_TONES" : p.getBoxMode();
                    boolean valid = n > 0 && (mode.equals("SINGLE_TONE") || p.getTotalUnits() % n == 0);
                    ManagerBoxPresentationResponse res = new ManagerBoxPresentationResponse();
                    res.setProductId(p.getProductId());
                    res.setTotalUnits(p.getTotalUnits());
                    res.setBoxMode(mode);
                    res.setCostPerBox(p.getCostPerBox());
                    res.setActiveVariants(n);
                    res.setUnitsPerVariant(valid
                            ? (mode.equals("SINGLE_TONE") ? p.getTotalUnits() : p.getTotalUnits() / n)
                            : null);
                    res.setValid(valid);
                    return res;
                });
    }
}
