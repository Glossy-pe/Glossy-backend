package com.example.service.manager.variant;

import com.example.dto.manager.request.variant.ManagerVariantBulkRequest;
import com.example.dto.manager.request.variant.ManagerVariantRequest;
import com.example.dto.manager.request.variant.ManagerVariantDiscountRequest;
import com.example.dto.manager.response.variant.ManagerVariantResponse;
import com.example.dto.manager.response.variant.ManagerVariantQueryProjectionResponse;
import com.example.entity.ProductVariant;
import com.example.exception.ResourceNotFoundException;
import com.example.mapper.manager.ManagerVariantMapper;
import com.example.repository.ProductRepository;
import com.example.repository.VariantRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.util.ArrayList;
import java.util.List;

@Service
public class ManagerVariantService {

    @Autowired
    private VariantRepository variantRepository;

    @Autowired
    private ProductRepository productRepository;


    @Autowired
    private ManagerVariantMapper managerVariantMapper;

    public Flux<ManagerVariantResponse> getAllVariants() {
        return variantRepository.findAll().map(managerVariantMapper::toResponse);
    }

    public Mono<ManagerVariantResponse> getVariantById(Long id) {
        return variantRepository.findById(id)
                .map(managerVariantMapper::toResponse);
    }

    public Flux<ManagerVariantResponse> getVariantByProductId(Long id) {
        return variantRepository.findByProductId(id)
                .map(managerVariantMapper::toResponse);
    }

    public Mono<ManagerVariantResponse> create(ManagerVariantRequest request) {
        if (request.getStock() < 0)
            return Mono.error(new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "El stock debe ser 0 o mayor."));
        ProductVariant entity = managerVariantMapper.toEntity(request);

        return variantRepository.save(entity)
                .map(managerVariantMapper::toResponse);
    }

    public Mono<Void> deductStock(Long variantId, int quantity) {
        return variantRepository.deductStock(variantId, quantity)
                .flatMap(rows -> {
                    if (rows > 0) return Mono.<Void>empty();
                    return variantRepository.existsById(variantId)
                            .flatMap(exists -> exists
                                    ? Mono.<Void>error(new IllegalStateException("Insufficient stock for variant id: " + variantId))
                                    : Mono.<Void>error(new ResourceNotFoundException("Variant not found with id: " + variantId)));
                });
    }

    @Transactional
    public Mono<ManagerVariantResponse> update(Long id, ManagerVariantRequest request) {
        if (request.getPrice() == null || request.getPrice().signum() < 0)
            return Mono.error(new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "El precio debe ser 0 o mayor."));
        if (request.getStock() < 0)
            return Mono.error(new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "El stock debe ser 0 o mayor."));
        return variantRepository.findById(id)
                .flatMap(variant -> {
                    managerVariantMapper.updateEntity(request, variant);
                    return variantRepository.save(variant);
                })
                .map(managerVariantMapper::toResponse);
    }

    @Transactional
    public Mono<ManagerVariantResponse> setDiscount(Long id, ManagerVariantDiscountRequest request) {
        if (request.getDiscountPercent() == null || request.getDiscountPercent().signum() < 0
                || request.getDiscountPercent().compareTo(new java.math.BigDecimal("80")) > 0)
            return Mono.error(new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "El descuento debe estar entre 0% y 80%"));
        if (request.getDiscountStartAt() != null && request.getDiscountEndAt() != null
                && !request.getDiscountEndAt().isAfter(request.getDiscountStartAt()))
            return Mono.error(new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "La fecha final debe ser posterior a la inicial"));
        return variantRepository.findById(id)
                .switchIfEmpty(Mono.error(new ResourceNotFoundException("Variant not found with id: " + id)))
                .flatMap(variant -> {
                    variant.setDiscountPercent(request.getDiscountPercent());
                    variant.setDiscountStartAt(request.getDiscountPercent().signum() == 0 ? null : request.getDiscountStartAt());
                    variant.setDiscountEndAt(request.getDiscountPercent().signum() == 0 ? null : request.getDiscountEndAt());
                    return variantRepository.save(variant);
                })
                .map(managerVariantMapper::toResponse);
    }

    public Mono<Void> delete(Long id) {
        return variantRepository.deleteById(id);
    }

    public Mono<Void> restoreStock(Long variantId, int quantity) {
        return variantRepository.restoreStock(variantId, quantity)
                .flatMap(rows -> rows > 0
                        ? Mono.<Void>empty()
                        : Mono.<Void>error(new ResourceNotFoundException("Variant not found with id: " + variantId)));
    }

    @Transactional
    public Mono<Void> deductStockForOrder(Long variantId, int quantity, Long orderItemId) {
        if (quantity <= 0) return Mono.empty();
        return deductStock(variantId, quantity);
    }

    @Transactional
    public Mono<Void> restoreStockForOrder(Long orderItemId, Long variantId, int quantity) {
        if (quantity <= 0) return Mono.empty();
        return restoreStock(variantId, quantity);
    }

    public Mono<ManagerVariantQueryProjectionResponse> getVariantDetail(Long variantId) {
        return variantRepository.findVariantDetailById(variantId)
                .switchIfEmpty(Mono.error(new ResourceNotFoundException("Variant not found with id: " + variantId)));
    }

    @Transactional
    public Flux<ManagerVariantResponse> createBulk(ManagerVariantBulkRequest r) {
        if (r.getProductId() == null)
            return bad("productId es obligatorio");
        if (r.getCount() == null || r.getCount() < 1 || r.getCount() > 100)
            return bad("La cantidad debe estar entre 1 y 100");
        if (r.getCost() == null || r.getCost().signum() < 0
                || r.getPrice() == null || r.getPrice().signum() < 0)
            return bad("Costo y precio deben ser 0 o mayores");

        Long productId = r.getProductId();
        String toneCode = r.getToneCode() != null ? r.getToneCode() : "#000000";

        return productRepository.existsById(productId)
                .flatMapMany(exists -> {
                    if (!exists) {
                        return Flux.<ProductVariant>error(
                                new ResourceNotFoundException("Product not found with id: " + productId));
                    }
                    return variantRepository.findMaxPositionByProductId(productId)
                            .flatMapMany(max -> {
                                List<ProductVariant> list = new ArrayList<>();
                                for (int i = 1; i <= r.getCount(); i++) {
                                    int n = max + i;
                                    ProductVariant v = new ProductVariant();
                                    v.setProductId(productId);
                                    v.setToneName("#" + n);
                                    v.setToneCode(toneCode);
                                    v.setCost(r.getCost());
                                    v.setPrice(r.getPrice());
                                    v.setStock(0);
                                    v.setPosition(n);
                                    v.setActive(true);
                                    list.add(v);
                                }
                                return variantRepository.saveAll(list);
                            });
                })
                .map(managerVariantMapper::toResponse);
    }

    private Flux<ManagerVariantResponse> bad(String msg) {
        return Flux.error(new ResponseStatusException(HttpStatus.BAD_REQUEST, msg));
    }
}
