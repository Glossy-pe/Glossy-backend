package com.example.controller.guest;

import com.example.dto.guest.response.product.CatalogFiltersResponse;
import com.example.dto.guest.response.product.FacetGroupResponse;
import com.example.service.manager.product.ManagerProductFacetService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

@RestController
@RequiredArgsConstructor
@RequestMapping("/guest/facets")
public class GuestProductFacetController {
    private final ManagerProductFacetService facets;

    @GetMapping
    public Flux<FacetGroupResponse> groups(@RequestParam(required = false) Long categoryId) {
        return facets.getGuestGroups(categoryId);
    }

    @GetMapping("/filters")
    public Mono<CatalogFiltersResponse> filters(@RequestParam(required = false) Long categoryId) {
        return facets.getCatalogFilters(categoryId);
    }
}
