package com.example.config;

import com.example.service.manager.variant.ManagerStockHistoryService;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

@Component
public class StockHistoryInitializer implements ApplicationRunner {
    private final ManagerStockHistoryService stockHistoryService;

    public StockHistoryInitializer(ManagerStockHistoryService stockHistoryService) {
        this.stockHistoryService = stockHistoryService;
    }

    @Override
    public void run(ApplicationArguments args) {
        stockHistoryService.initializeSchemaAndOpeningBalances().block();
    }
}
