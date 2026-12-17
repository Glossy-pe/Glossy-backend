package com.example.service.manager.brand;

import com.example.dto.manager.request.brand.ManagerBrandRequest;
import com.example.dto.manager.response.brand.ManagerBrandDetailResponse;
import com.example.dto.manager.response.brand.ManagerBrandResponse;
import com.example.entity.Brand;
import com.example.exception.ResourceNotFoundException;
import com.example.mapper.manager.ManagerProductMapper;
import com.example.repository.BrandRepository;
import com.example.repository.ProductRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.text.Normalizer;
import java.util.Locale;

@Service
public class ManagerBrandService {

    @Autowired
    private BrandRepository brandRepository;

    @Autowired
    private ProductRepository productRepository;

    @Autowired
    private ManagerProductMapper productMapper;

    public Flux<ManagerBrandResponse> getAll() {
        return brandRepository.findAllByOrderByNameAsc()
                .flatMapSequential(brand ->
                        productRepository.countByBrandId(brand.getId())
                                .map(count -> toResponse(brand, count))
                );
    }

    public Mono<ManagerBrandDetailResponse> getById(Long id) {
        return brandRepository.findById(id)
                .switchIfEmpty(Mono.error(new ResourceNotFoundException("Brand not found with id: " + id)))
                .flatMap(brand ->
                        productRepository.findByBrandIdOrderByNameAsc(brand.getId())
                                .map(productMapper::toResponse)
                                .collectList()
                                .map(products -> {
                                    ManagerBrandDetailResponse res = new ManagerBrandDetailResponse();
                                    res.setId(brand.getId());
                                    res.setName(brand.getName());
                                    res.setSlug(brand.getSlug());
                                    res.setDescription(brand.getDescription());
                                    res.setActive(brand.getActive());
                                    res.setCreatedAt(brand.getCreatedAt());
                                    res.setUpdatedAt(brand.getUpdatedAt());
                                    res.setProducts(products);
                                    return res;
                                })
                );
    }

    public Mono<ManagerBrandResponse> create(ManagerBrandRequest request) {
        String cleanName = request.getName().trim();
        Brand brand = new Brand();
        brand.setName(cleanName);
        brand.setSlug(toSlug(cleanName));
        brand.setDescription(request.getDescription() != null ? request.getDescription().trim() : null);
        brand.setActive(request.getActive() == null || request.getActive());

        return brandRepository.save(brand)
                .map(saved -> toResponse(saved, 0L))
                .onErrorMap(DuplicateKeyException.class,
                        e -> new ResponseStatusException(HttpStatus.CONFLICT, "Ya existe una marca con ese nombre"));
    }

    public Mono<ManagerBrandResponse> update(Long id, ManagerBrandRequest request) {
        String cleanName = request.getName().trim();
        return brandRepository.findById(id)
                .switchIfEmpty(Mono.error(new ResourceNotFoundException("Brand not found with id: " + id)))
                .flatMap(brand -> {
                    brand.setName(cleanName);
                    brand.setSlug(toSlug(cleanName));
                    brand.setDescription(request.getDescription() != null ? request.getDescription().trim() : null);
                    if (request.getActive() != null) {
                        brand.setActive(request.getActive());
                    }
                    return brandRepository.save(brand);
                })
                .flatMap(saved ->
                        productRepository.countByBrandId(saved.getId())
                                .map(count -> toResponse(saved, count))
                )
                .onErrorMap(DuplicateKeyException.class,
                        e -> new ResponseStatusException(HttpStatus.CONFLICT, "Ya existe una marca con ese nombre"));
    }

    public Mono<Void> delete(Long id) {
        return brandRepository.findById(id)
                .switchIfEmpty(Mono.error(new ResourceNotFoundException("Brand not found with id: " + id)))
                .flatMap(brand -> brandRepository.deleteById(id));
    }

    private ManagerBrandResponse toResponse(Brand b, Long productsCount) {
        ManagerBrandResponse res = new ManagerBrandResponse();
        res.setId(b.getId());
        res.setName(b.getName());
        res.setSlug(b.getSlug());
        res.setDescription(b.getDescription());
        res.setActive(b.getActive());
        res.setCreatedAt(b.getCreatedAt());
        res.setUpdatedAt(b.getUpdatedAt());
        res.setProductsCount(productsCount);
        return res;
    }

    private String toSlug(String input) {
        String normalized = Normalizer.normalize(input, Normalizer.Form.NFD)
                .replaceAll("\\p{InCombiningDiacriticalMarks}+", "")
                .toLowerCase(Locale.ROOT)
                .replaceAll("[^a-z0-9]+", "-")
                .replaceAll("(^-|-$)", "");
        return normalized.isEmpty() ? "brand-" + System.currentTimeMillis() : normalized;
    }
}
