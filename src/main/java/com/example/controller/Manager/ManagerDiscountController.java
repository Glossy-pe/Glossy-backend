package com.example.controller.Manager;

import com.example.service.discount.DiscountCampaignService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

@RestController
@RequiredArgsConstructor
@RequestMapping("/manager/discounts")
public class ManagerDiscountController {
    private final DiscountCampaignService service;

    @GetMapping
    public Flux<DiscountCampaignService.DiscountCampaignDto> listAll() {
        return service.listAll();
    }

    @PostMapping
    public Mono<DiscountCampaignService.DiscountCampaignDto> create(
            @RequestBody DiscountCampaignService.SaveDiscountRequest request) {
        return service.create(request);
    }

    @PutMapping("/{id}")
    public Mono<DiscountCampaignService.DiscountCampaignDto> update(
            @PathVariable Long id,
            @RequestBody DiscountCampaignService.SaveDiscountRequest request) {
        return service.update(id, request);
    }

    @PatchMapping("/{id}/toggle")
    public Mono<DiscountCampaignService.DiscountCampaignDto> toggle(@PathVariable Long id) {
        return service.toggleActive(id);
    }

    @DeleteMapping("/{id}")
    public Mono<Void> delete(@PathVariable Long id) {
        return service.delete(id);
    }
}
