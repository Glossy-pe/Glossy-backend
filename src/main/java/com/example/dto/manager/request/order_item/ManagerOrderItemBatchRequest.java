package com.example.dto.manager.request.order_item;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import lombok.Getter;
import lombok.Setter;

import java.util.List;

@Getter
@Setter
public class ManagerOrderItemBatchRequest {

    private List<Long> deleteIds = List.of();

    @Valid
    private List<UpdateItem> update = List.of();

    @Valid
    private List<ManagerOrderItemRequest> create = List.of();

    @Getter
    @Setter
    public static class UpdateItem extends ManagerOrderItemRequest {
        @NotNull(message = "El id del item es requerido para actualizar")
        private Long id;
    }
}
