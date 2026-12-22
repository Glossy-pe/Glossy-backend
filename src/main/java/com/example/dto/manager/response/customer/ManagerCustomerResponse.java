package com.example.dto.manager.response.customer;

import com.example.dto.manager.response.auditable.AuditableResponse;
import lombok.Getter;
import lombok.Setter;

@Getter
@Setter
public class ManagerCustomerResponse extends AuditableResponse {

    private Long id;

    private String name;

    private String alias;

    private String address;

    private String dni;

    private String guestAccountUsername;

    private String guestAccountEmail;

    private Long ordersCount;
}
