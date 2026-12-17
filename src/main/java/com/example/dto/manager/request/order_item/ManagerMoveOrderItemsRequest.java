package com.example.dto.manager.request.order_item;

import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import lombok.Getter;
import lombok.Setter;

import java.util.List;

@Getter
@Setter
public class ManagerMoveOrderItemsRequest {

    @NotEmpty(message = "Debes seleccionar al menos un item")
    private List<Long> orderItemIds;

    @NotNull(message = "La orden destino es requerida")
    private Long targetOrderId;
}
