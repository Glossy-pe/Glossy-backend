package com.example.dto.manager.response.brand;

import com.example.dto.manager.response.auditable.AuditableResponse;
import com.example.dto.manager.response.product.ManagerProductResponse;
import lombok.Getter;
import lombok.Setter;

import java.util.List;

@Getter
@Setter
public class ManagerBrandDetailResponse extends AuditableResponse {

    private Long id;

    private String name;

    private String slug;

    private String description;

    private Boolean active;

    private List<ManagerProductResponse> products;
}
