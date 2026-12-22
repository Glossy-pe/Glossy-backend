package com.example.dto.manager.request.customer;

import jakarta.validation.constraints.NotBlank;
import lombok.Getter;
import lombok.Setter;

@Getter
@Setter
public class ManagerCustomerRequest {

    @NotBlank(message = "El nombre del cliente es requerido")
    private String name;

    private String alias;

    private String address;

    private String dni;

    private String guestAccountUsername;

    private String guestAccountEmail;
}
