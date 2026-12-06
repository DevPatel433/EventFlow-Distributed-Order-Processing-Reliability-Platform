package com.eventflow.api;

import com.eventflow.domain.InventoryItem;
import com.eventflow.service.InventoryService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import java.math.BigDecimal;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/inventory")
public class InventoryController {

    public record StockRequest(@Min(0) int available, @NotNull @DecimalMin("0.01") BigDecimal unitPrice) {}

    public record StockResponse(String sku, int available, int reserved, BigDecimal unitPrice) {
        static StockResponse from(InventoryItem i) {
            return new StockResponse(i.getSku(), i.getAvailable(), i.getReserved(), i.getUnitPrice());
        }
    }

    private final InventoryService service;

    public InventoryController(InventoryService service) {
        this.service = service;
    }

    /** Admin only (see SecurityConfig): set stock level and price for a SKU. */
    @PutMapping("/{sku}")
    public StockResponse put(@PathVariable String sku, @Valid @RequestBody StockRequest request) {
        return StockResponse.from(service.upsert(sku, request.available(), request.unitPrice()));
    }

    @GetMapping("/{sku}")
    public ResponseEntity<StockResponse> get(@PathVariable String sku) {
        return service.find(sku).map(i -> ResponseEntity.ok(StockResponse.from(i)))
                .orElse(ResponseEntity.notFound().build());
    }
}
