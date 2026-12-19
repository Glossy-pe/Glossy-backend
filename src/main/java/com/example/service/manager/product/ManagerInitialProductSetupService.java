package com.example.service.manager.product;

import com.example.dto.manager.request.box_presentation.ManagerBoxPresentationRequest;
import com.example.dto.manager.request.product.ManagerInitialProductSetupRequest;
import com.example.dto.manager.request.pucharse.ManagerBoxPurchaseRequest;
import com.example.dto.manager.request.variant.ManagerVariantBulkRequest;
import com.example.dto.manager.response.pucharse.ManagerPurchaseResponse;
import com.example.dto.manager.response.variant.ManagerVariantResponse;
import com.example.repository.ProductRepository;
import com.example.repository.VariantRepository;
import com.example.service.manager.box_presentation.ManagerBoxPresentationService;
import com.example.service.manager.pucharse.ManagerBoxPurchaseService;
import com.example.service.manager.variant.ManagerVariantService;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import reactor.core.publisher.Mono;

@Service
public class ManagerInitialProductSetupService {
    private final ProductRepository productRepository;
    private final VariantRepository variantRepository;
    private final ManagerBoxPresentationService presentationService;
    private final ManagerVariantService variantService;
    private final ManagerBoxPurchaseService boxPurchaseService;

    public ManagerInitialProductSetupService(
            ProductRepository productRepository,
            VariantRepository variantRepository,
            ManagerBoxPresentationService presentationService,
            ManagerVariantService variantService,
            ManagerBoxPurchaseService boxPurchaseService) {
        this.productRepository = productRepository;
        this.variantRepository = variantRepository;
        this.presentationService = presentationService;
        this.variantService = variantService;
        this.boxPurchaseService = boxPurchaseService;
    }

    @Transactional
    public Mono<SetupResult> setup(Long productId, ManagerInitialProductSetupRequest request) {
        return Mono.defer(() -> {
            validate(request);
            return productRepository.existsById(productId);
        }).flatMap(exists -> {
            if (!exists) return Mono.error(new ResponseStatusException(HttpStatus.NOT_FOUND, "No existe el producto"));
            return variantRepository.findByProductId(productId).hasElements();
        }).flatMap(hasVariants -> {
            if (hasVariants) return Mono.error(new ResponseStatusException(HttpStatus.CONFLICT,
                    "La configuración inicial solo está disponible para productos sin variantes"));

            ManagerBoxPresentationRequest presentation = new ManagerBoxPresentationRequest();
            presentation.setTotalUnits(request.getUnitsPerBox());
            presentation.setBoxMode("MIXED_TONES");
            presentation.setCostPerBox(request.getCostPerBox());
            return presentationService.save(productId, presentation)
                    .then(Mono.defer(() -> {
                        ManagerVariantBulkRequest variants = new ManagerVariantBulkRequest();
                        variants.setProductId(productId);
                        variants.setCount(request.getVariantCount());
                        variants.setStock(0);
                        variants.setCost(request.getCostPerBox().divide(
                                BigDecimal.valueOf(request.getUnitsPerBox()), 4, RoundingMode.HALF_UP));
                        variants.setPrice(request.getPricePerUnit());
                        variants.setToneCode("#000000");
                        return variantService.createBulk(variants).collectList();
                    }))
                    .flatMap(createdVariants -> registerInitialBoxes(productId, request)
                            .map(boxes -> new SetupResult(productId, createdVariants.size(), boxes.size())));
        });
    }

    private Mono<List<ManagerPurchaseResponse>> registerInitialBoxes(
            Long productId, ManagerInitialProductSetupRequest request) {
        if (request.getBoxCount() == 0) return Mono.just(List.of());
        ManagerBoxPurchaseRequest purchase = new ManagerBoxPurchaseRequest();
        purchase.setProductId(productId);
        purchase.setBoxCount(request.getBoxCount());
        purchase.setCostPerBox(request.getCostPerBox());
        purchase.setNotes("Ingreso inicial de boxes desde la configuración del producto");
        return boxPurchaseService.registerBoxes(purchase);
    }

    private void validate(ManagerInitialProductSetupRequest request) {
        if (request == null || request.getUnitsPerBox() == null || request.getUnitsPerBox() < 1)
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Indica las unidades del box");
        if (request.getVariantCount() == null || request.getVariantCount() < 1 || request.getVariantCount() > 100)
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "La cantidad de variantes debe estar entre 1 y 100");
        if (request.getUnitsPerBox() % request.getVariantCount() != 0)
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "Las unidades del box deben dividirse exactamente entre sus variantes");
        if (request.getCostPerBox() == null || request.getCostPerBox().signum() < 0
                || request.getPricePerUnit() == null || request.getPricePerUnit().signum() < 0)
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Costo por box y precio por unidad deben ser 0 o mayores");
        if (request.getBoxCount() == null || request.getBoxCount() < 0 || request.getBoxCount() > 100)
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "La cantidad de boxes debe estar entre 0 y 100");
    }

    public record SetupResult(Long productId, int variantsCreated, int boxesAdded) {}
}
