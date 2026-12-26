package com.example.controller.Manager;

import com.example.service.manager.catalog.ManagerCatalogPdfService;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.http.codec.multipart.FilePart;
import org.springframework.web.bind.annotation.*;
import reactor.core.publisher.Mono;

import java.util.List;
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

    @GetMapping("/job")
    public Mono<Map<String, Object>> getJobStatus(@RequestParam(defaultValue = "prod") String env) {
        return Mono.just(catalogPdfService.getJobStatus(env));
    }

    @PostMapping("/generate")
    public Mono<Map<String, Object>> generate(
            @RequestParam(defaultValue = "prod") String env,
            @RequestParam(defaultValue = "false") boolean force,
            @RequestParam(required = false) List<String> categories) {
        return catalogPdfService.startGeneration(env, force, categories);
    }

    @PostMapping("/cancel")
    public Mono<Map<String, Object>> cancel(@RequestParam(defaultValue = "prod") String env) {
        return Mono.just(catalogPdfService.cancelGeneration(env));
    }

    @DeleteMapping("/reset")
    public Mono<Map<String, Object>> reset(@RequestParam(defaultValue = "prod") String env) {
        return catalogPdfService.resetCatalog(env);
    }

    @PostMapping(value = "/intro/{slot}", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public Mono<Map<String, Object>> uploadIntroPage(
            @PathVariable int slot,
            @RequestParam(defaultValue = "prod") String env,
            @RequestPart("file") FilePart file) {
        return catalogPdfService.uploadIntroPdf(env, slot, file);
    }

    @DeleteMapping("/intro/{slot}")
    public Mono<Map<String, Object>> resetIntroPage(
            @PathVariable int slot,
            @RequestParam(defaultValue = "prod") String env) {
        return catalogPdfService.resetIntroPdf(env, slot);
    }
}
