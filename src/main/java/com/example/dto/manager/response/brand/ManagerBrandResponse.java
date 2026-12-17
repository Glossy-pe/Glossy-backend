package com.example.dto.manager.response.brand;

import com.example.dto.manager.response.auditable.AuditableResponse;
import lombok.Getter;
import lombok.Setter;

@Getter
@Setter
public class ManagerBrandResponse extends AuditableResponse {

    private Long id;

    private String name;

    private String slug;

    private String description;

    private Boolean active;

    private Long productsCount;
}
