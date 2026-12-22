package com.example.dto.manager.response.customer;

import com.example.dto.manager.response.auditable.AuditableResponse;
import com.example.dto.manager.response.order.ManagerOrderResponseFull;
import lombok.Getter;
import lombok.Setter;

import java.util.List;

@Getter
@Setter
public class ManagerCustomerDetailResponse extends AuditableResponse {

    private Long id;

    private String name;

    private String alias;

    private String address;

    private String dni;

    private String guestAccountUsername;

    private String guestAccountEmail;

    private List<ManagerOrderResponseFull> orders;
}
