package com.example.dto.manager.request.brand;

import jakarta.validation.constraints.NotBlank;
import lombok.Getter;
import lombok.Setter;

@Getter
@Setter
public class ManagerBrandRequest {

    @NotBlank(message = "El nombre de la marca es requerido")
    private String name;

    private String description;

    private Boolean active = true;
}
