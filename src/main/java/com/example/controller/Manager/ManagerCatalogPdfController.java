package com.example.controller.Manager;

import com.example.service.manager.catalog.ManagerCatalogPdfService;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.*;
import reactor.core.publisher.Mono;

import java.util.Map;

@RestController
@RequestMapping("/manager/catalog-pdf")
@RequiredArgsConstructor
public class ManagerCatalogPdfController {

    @Autowired
    private ManagerCatalogPdfService catalogPdfService;

    @GetMapping("/status")
    public Mono<Map<String, Object>> getStatus(@RequestParam(defaultValue = "prod") String env) {
        return catalogPdfService.getStatus(env);
    }

    @PostMapping("/generate")
    public Mono<Map<String, Object>> generate(
            @RequestParam(defaultValue = "prod") String env,
            @RequestParam(defaultValue = "false") boolean force) {
        return catalogPdfService.generate(env, force);
    }

    @PostMapping("/open-folder")
    public Mono<Map<String, Object>> openFolder(@RequestParam(defaultValue = "prod") String env) {
        return catalogPdfService.openLocalFolder(env);
    }
}
