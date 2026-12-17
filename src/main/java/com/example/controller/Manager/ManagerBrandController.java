package com.example.controller.Manager;

import com.example.dto.manager.request.brand.ManagerBrandRequest;
import com.example.dto.manager.response.brand.ManagerBrandDetailResponse;
import com.example.dto.manager.response.brand.ManagerBrandResponse;
import com.example.service.manager.brand.ManagerBrandService;
import jakarta.validation.Valid;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.*;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

@RestController
@RequestMapping("/manager/brands")
public class ManagerBrandController {

    @Autowired
    private ManagerBrandService managerBrandService;

    @GetMapping
    public Flux<ManagerBrandResponse> getAll() {
        return managerBrandService.getAll();
    }

    @GetMapping("/{id}")
    public Mono<ManagerBrandDetailResponse> getById(@PathVariable Long id) {
        return managerBrandService.getById(id);
    }

    @PostMapping
    public Mono<ManagerBrandResponse> create(@Valid @RequestBody ManagerBrandRequest request) {
        return managerBrandService.create(request);
    }

    @PutMapping("/{id}")
    public Mono<ManagerBrandResponse> update(
            @PathVariable Long id,
            @Valid @RequestBody ManagerBrandRequest request
    ) {
        return managerBrandService.update(id, request);
    }

    @DeleteMapping("/{id}")
    public Mono<Void> delete(@PathVariable Long id) {
        return managerBrandService.delete(id);
    }
}
