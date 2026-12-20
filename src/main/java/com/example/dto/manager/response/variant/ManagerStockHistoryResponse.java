package com.example.dto.manager.response.variant;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Getter @Setter @NoArgsConstructor
public class ManagerStockHistoryResponse {
    private Long productId;
    private String boxMode;
    private Integer boxUnits;
    private Integer unitsPerVariant;
    private BigDecimal costPerBox;
    private boolean boxConfigurationStored;
    private List<Variant> variants = new ArrayList<>();
    private List<Batch> batches = new ArrayList<>();

    @Getter @Setter @NoArgsConstructor
    public static class Variant {
        private Long id;
        private String toneName;
        private String toneCode;
        private BigDecimal cost;
        private Integer stock;
        private Boolean active;
        private Boolean deleted;
    }

    @Getter @Setter @NoArgsConstructor
    public static class Batch {
        private Long id;
        private String type;
        private String boxMode;
        private LocalDateTime receivedAt;
        private String notes;
        private List<Unit> units = new ArrayList<>();
    }

    @Getter @Setter @NoArgsConstructor
    public static class Unit {
        private Long id;
        private Long variantId;
        private String toneName;
        private String toneCode;
        private Integer unitNumber;
        private String state;
        private String manualNote;
        private Long orderItemId;
        private Long orderId;
        private String orderCode;
        private String customerName;
        private LocalDateTime orderDate;
        private List<Event> events = new ArrayList<>();
    }

    @Getter @Setter @NoArgsConstructor
    public static class Event {
        private Long id;
        private String type;
        private LocalDateTime occurredAt;
        private Long orderId;
        private String orderCode;
        private String customerName;
        private String note;
    }
}
