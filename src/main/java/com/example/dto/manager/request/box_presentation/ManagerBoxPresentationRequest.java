package com.example.dto.manager.request.box_presentation;

import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Getter
@Setter
@NoArgsConstructor
public class ManagerBoxPresentationRequest {
    private Integer totalUnits;
    private String boxMode;
    private java.math.BigDecimal costPerBox;
    private Boolean resetHistory;
}
