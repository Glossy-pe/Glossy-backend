package com.example.controller.Manager;

import com.example.dto.manager.request.ManagerCategoryRequest;
import com.example.dto.manager.response.category.ManagerCategoryResponse;
import com.example.service.manager.category.ManagerCategoryService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.MediaType;
import org.springframework.http.codec.multipart.FilePart;
import org.springframework.web.bind.annotation.*;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

@RestController
@RequestMapping("/manager/categories")
@RequiredArgsConstructor
public class ManagerCategoryController {
    private final ManagerCategoryService managerCategoryService;

    @GetMapping
    public Flux<ManagerCategoryResponse> getAll() {
        return managerCategoryService.getAllCategories();
    }

    @PostMapping
    public Mono<ManagerCategoryResponse> create(@RequestBody ManagerCategoryRequest request) {
        return managerCategoryService.create(request);
    }

    @PutMapping("/{id}")
    public Mono<ManagerCategoryResponse> update(
            @PathVariable Long id,
            @RequestBody ManagerCategoryRequest request) {
        return managerCategoryService.update(id, request);
    }

    @PostMapping(value = "/{id}/image", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public Mono<ManagerCategoryResponse> uploadImage(
            @PathVariable Long id,
            @RequestPart("file") FilePart file) {
        return managerCategoryService.uploadImage(id, file);
    }

    @DeleteMapping("/{id}/image")
    public Mono<ManagerCategoryResponse> removeImage(@PathVariable Long id) {
        return managerCategoryService.removeImage(id);
    }
}
