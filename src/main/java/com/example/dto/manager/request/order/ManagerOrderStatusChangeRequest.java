package com.example.dto.manager.request.order;

import jakarta.validation.constraints.NotNull;
import lombok.Getter;
import lombok.Setter;

@Getter
@Setter
public class ManagerOrderStatusChangeRequest {

    @NotNull(message = "El estado destino es requerido")
    private Long orderStatusId;
}
