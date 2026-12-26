package com.example.service.manager.category;

import com.example.dto.manager.request.ManagerCategoryRequest;
import com.example.dto.manager.response.category.ManagerCategoryResponse;
import com.example.entity.Category;
import com.example.exception.ResourceNotFoundException;
import com.example.mapper.manager.ManagerCategoryMapper;
import com.example.repository.CategoryRepository;
import com.example.service.manager.images.CloudflareStorageService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.codec.multipart.FilePart;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.util.Comparator;

@Service
public class ManagerCategoryService {

    @Autowired
    private CategoryRepository categoryRepository;

    @Autowired
    private ManagerCategoryMapper managerCategoryMapper;

    @Autowired
    private CloudflareStorageService cloudflareStorageService;

    public Flux<ManagerCategoryResponse> getAllCategories() {
        return categoryRepository.findAll()
                .filter(c -> !Boolean.TRUE.equals(c.getDeleted()))
                .sort(Comparator.comparing(Category::getId))
                .map(managerCategoryMapper::toResponse);
    }

    public Mono<ManagerCategoryResponse> create(ManagerCategoryRequest request) {
        String name = request != null && request.getName() != null ? request.getName().trim() : "";
        if (name.isEmpty()) {
            return Mono.error(new ResponseStatusException(HttpStatus.BAD_REQUEST, "El nombre de la categoría es obligatorio."));
        }
        Category category = new Category();
        category.setName(name);
        category.setImage(request.getImage());
        return categoryRepository.save(category)
                .map(managerCategoryMapper::toResponse);
    }

    public Mono<ManagerCategoryResponse> update(Long id, ManagerCategoryRequest request) {
        String name = request != null && request.getName() != null ? request.getName().trim() : "";
        if (name.isEmpty()) {
            return Mono.error(new ResponseStatusException(HttpStatus.BAD_REQUEST, "El nombre de la categoría es obligatorio."));
        }
        return categoryRepository.findById(id)
                .switchIfEmpty(Mono.error(new ResourceNotFoundException("Category not found with id: " + id)))
                .flatMap(category -> {
                    category.setName(name);
                    if (request.getImage() != null) {
                        category.setImage(request.getImage().trim().isEmpty() ? null : request.getImage().trim());
                    }
                    return categoryRepository.save(category);
                })
                .map(managerCategoryMapper::toResponse);
    }

    public Mono<ManagerCategoryResponse> uploadImage(Long id, FilePart file) {
        if (file == null) {
            return Mono.error(new ResponseStatusException(HttpStatus.BAD_REQUEST, "Selecciona una imagen."));
        }
        return categoryRepository.findById(id)
                .switchIfEmpty(Mono.error(new ResourceNotFoundException("Category not found with id: " + id)))
                .flatMap(category -> cloudflareStorageService.upload(file, "categories/" + id)
                        .flatMap(url -> {
                            category.setImage(url);
                            return categoryRepository.save(category);
                        }))
                .map(managerCategoryMapper::toResponse);
    }

    public Mono<ManagerCategoryResponse> removeImage(Long id) {
        return categoryRepository.findById(id)
                .switchIfEmpty(Mono.error(new ResourceNotFoundException("Category not found with id: " + id)))
                .flatMap(category -> {
                    category.setImage(null);
                    return categoryRepository.save(category);
                })
                .map(managerCategoryMapper::toResponse);
    }
}
