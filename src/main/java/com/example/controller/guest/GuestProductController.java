package com.example.controller.guest;

import com.example.dto.admin.response.page.PageResponse;
import com.example.dto.guest.response.product.GuestProductResponseFull;
import com.example.service.guest.product.GuestProductRestFullService;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import reactor.core.publisher.Flux;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.*;

import reactor.core.publisher.Mono;

import java.math.BigDecimal;
import java.util.List;

@RestController
@RequestMapping("/guest/products")
@RequiredArgsConstructor
public class GuestProductController {

    private final GuestProductRestFullService guestProductRestFullService;

    @GetMapping("/full")
    public Mono<PageResponse<GuestProductResponseFull>> getAllProductsFull(
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "10") int size,
            @RequestParam(required = false) Long categoryId,
            @RequestParam(required = false) String sort,
            @RequestParam(required = false) List<Long> facetIds,
            @RequestParam(required = false) List<Long> brandIds,
            @RequestParam(required = false) BigDecimal minPrice,
            @RequestParam(required = false) BigDecimal maxPrice,
            @RequestParam(required = false) Integer minRating,
            @RequestParam(defaultValue = "retail") String audience) {

        if (isWholesale(audience)) {
            return guestProductRestFullService.getWholesaleProductsFull(PageRequest.of(page, size));
        }
        return guestProductRestFullService.getAllProductsFull(
                PageRequest.of(page, size), categoryId, sort, facetIds, brandIds, minPrice, maxPrice, minRating);
    }

    @GetMapping("/{id}")
    public Mono<GuestProductResponseFull> getById(
            @PathVariable Long id,
            @RequestParam(defaultValue = "retail") String audience) {
        return guestProductRestFullService.getProductByIdFull(id, isWholesale(audience));
    }

    @GetMapping("/search")
    public Flux<GuestProductResponseFull> search(
            @RequestParam String q,
            @RequestParam(required = false) Long categoryId,
            @RequestParam(required = false) List<Long> facetIds,
            @RequestParam(required = false) List<Long> brandIds,
            @RequestParam(required = false) BigDecimal minPrice,
            @RequestParam(required = false) BigDecimal maxPrice,
            @RequestParam(required = false) Integer minRating) {
        return guestProductRestFullService.searchProductsFull(
                q, categoryId, facetIds, brandIds, minPrice, maxPrice, minRating);
    }

    private static boolean isWholesale(String audience) {
        return "wholesale".equalsIgnoreCase(audience);
    }
}
