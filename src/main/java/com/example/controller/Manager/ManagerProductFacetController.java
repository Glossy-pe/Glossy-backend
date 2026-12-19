package com.example.controller.Manager;

import com.example.dto.guest.response.product.FacetGroupResponse;
import com.example.service.manager.product.ManagerProductFacetService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.util.List;

@RestController
@RequiredArgsConstructor
@RequestMapping("/manager")
public class ManagerProductFacetController {
    private final ManagerProductFacetService facets;

    @GetMapping("/facets")
    public Flux<FacetGroupResponse> groups() { return facets.getGroups(true); }

    @PostMapping("/facets/groups")
    public Mono<FacetGroupResponse> createGroup(@RequestBody ValueRequest request) {
        return facets.createGroup(request.name());
    }

    @DeleteMapping("/facets/groups/{groupId}")
    public Mono<Void> deleteGroup(@PathVariable Long groupId) {
        return facets.deleteGroup(groupId);
    }

    @PostMapping("/facets/{group}/values")
    public Mono<Long> addValue(@PathVariable String group, @RequestBody ValueRequest request) {
        return facets.addValue(group, request.name());
    }

    @DeleteMapping("/facets/values/{valueId}")
    public Mono<Void> deleteValue(@PathVariable Long valueId) {
        return facets.deleteValue(valueId);
    }

    @GetMapping("/products/{productId}/facets")
    public Flux<Long> productFacets(@PathVariable Long productId) { return facets.getProductValueIds(productId); }

    @PutMapping("/products/{productId}/facets")
    public Mono<Void> setProductFacets(@PathVariable Long productId, @RequestBody List<Long> valueIds) {
        return facets.setProductValues(productId, valueIds);
    }

    public record ValueRequest(String name) {}
}
