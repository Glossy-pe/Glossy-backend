package com.example.dto.manager.response.order_status;

import lombok.Getter;
import lombok.Setter;

@Setter
@Getter
public class ManagerOrderStatusResponse {

    private Long id;

    private String code;

    private String description;

    private String hexColor;

    private Boolean reservesStock;
}
