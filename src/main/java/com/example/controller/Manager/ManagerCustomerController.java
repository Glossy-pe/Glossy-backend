package com.example.controller.Manager;

import com.example.dto.admin.response.page.PageResponse;
import com.example.dto.manager.request.customer.ManagerCustomerRequest;
import com.example.dto.manager.response.customer.ManagerCustomerDetailResponse;
import com.example.dto.manager.response.customer.ManagerCustomerResponse;
import com.example.service.manager.customer.ManagerCustomerService;
import jakarta.validation.Valid;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.PageRequest;
import org.springframework.web.bind.annotation.*;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

@RestController
@RequestMapping("/manager/customers")
public class ManagerCustomerController {

    @Autowired
    private ManagerCustomerService managerCustomerService;

    @GetMapping
    public Mono<PageResponse<ManagerCustomerResponse>> getAll(
            @RequestParam(required = false) String q,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "12") int size
    ) {
        return managerCustomerService.getAll(q, PageRequest.of(page, size));
    }

    @GetMapping("/search")
    public Flux<ManagerCustomerResponse> search(
            @RequestParam(required = false) String q,
            @RequestParam(defaultValue = "10") int limit
    ) {
        return managerCustomerService.search(q, limit);
    }

    @GetMapping("/{id}")
    public Mono<ManagerCustomerDetailResponse> getById(@PathVariable Long id) {
        return managerCustomerService.getById(id);
    }

    @PostMapping
    public Mono<ManagerCustomerResponse> create(@Valid @RequestBody ManagerCustomerRequest request) {
        return managerCustomerService.create(request);
    }

    @PutMapping("/{id}")
    public Mono<ManagerCustomerResponse> update(
            @PathVariable Long id,
            @Valid @RequestBody ManagerCustomerRequest request
    ) {
        return managerCustomerService.update(id, request);
    }

    @DeleteMapping("/{id}")
    public Mono<Void> delete(@PathVariable Long id) {
        return managerCustomerService.delete(id);
    }
}
