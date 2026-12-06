package com.eventflow.service;

import com.eventflow.domain.InventoryItem;
import com.eventflow.domain.InventoryRepository;
import java.math.BigDecimal;
import java.util.Optional;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class InventoryService {

    private final InventoryRepository repo;

    public InventoryService(InventoryRepository repo) {
        this.repo = repo;
    }

    @Transactional
    public InventoryItem upsert(String sku, int available, BigDecimal unitPrice) {
        InventoryItem item = repo.findById(sku).orElse(null);
        if (item == null) {
            return repo.save(new InventoryItem(sku, available, unitPrice));
        }
        item.restock(available, unitPrice);
        return item;
    }

    @Transactional(readOnly = true)
    public Optional<InventoryItem> find(String sku) {
        return repo.findById(sku);
    }
}
