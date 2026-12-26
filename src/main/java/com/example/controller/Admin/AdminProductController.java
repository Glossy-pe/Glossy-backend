package com.example.controller.Admin;

import com.example.dto.admin.response.page.PageResponse;
import com.example.dto.admin.response.product.AdminProductSummaryResponse;
import com.example.dto.manager.response.product.ManagerProductResponse;
import com.example.service.admin.product.AdminProductService;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.*;
import reactor.core.publisher.Mono;

@RestController
@RequestMapping("/admin/products")
@RequiredArgsConstructor
public class AdminProductController {

    @Autowired
    private AdminProductService adminProductService;

    @GetMapping
    public Mono<PageResponse<AdminProductSummaryResponse>> getProducts(
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "12") int size,
            @RequestParam(defaultValue = "deleted") String status,
            @RequestParam(required = false) String q) {
        return adminProductService.getProducts(page, size, status, q);
    }

    @PostMapping("/{id}/restore")
    public Mono<ManagerProductResponse> restore(@PathVariable Long id) {
        return adminProductService.restoreProduct(id);
    }
}
