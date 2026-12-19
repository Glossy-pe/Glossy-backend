package com.example.dto.manager.request.product;

import java.math.BigDecimal;
import lombok.Getter;
import lombok.Setter;

@Getter
@Setter
public class ManagerInitialProductSetupRequest {
    private Integer unitsPerBox;
    private Integer variantCount;
    private BigDecimal costPerBox;
    private BigDecimal pricePerUnit;
    private Integer boxCount;
}
