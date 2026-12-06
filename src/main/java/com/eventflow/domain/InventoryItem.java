package com.eventflow.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.math.BigDecimal;

/**
 * Stock for one SKU. {@code @Version} gives optimistic locking: two workers reserving the same SKU
 * concurrently cannot both succeed from the same snapshot; the loser gets an
 * OptimisticLockingFailureException and retries against fresh data. The DB CHECK (available >= 0)
 * is the backstop.
 */
@Entity
@Table(name = "inventory")
public class InventoryItem {

    @Id
    private String sku;

    @Column(nullable = false)
    private int available;

    @Column(nullable = false)
    private int reserved;

    @Column(name = "unit_price", nullable = false)
    private BigDecimal unitPrice;

    @Version
    private Long version;

    protected InventoryItem() {}

    public InventoryItem(String sku, int available, BigDecimal unitPrice) {
        this.sku = sku;
        this.available = available;
        this.reserved = 0;
        this.unitPrice = unitPrice;
    }

    public boolean canReserve(int quantity) {
        return quantity > 0 && available >= quantity;
    }

    public void reserve(int quantity) {
        if (!canReserve(quantity)) {
            throw new IllegalStateException("Cannot reserve " + quantity + " of " + sku + " (available " + available + ")");
        }
        available -= quantity;
        reserved += quantity;
    }

    /** Payment failed: put reserved stock back on the shelf. */
    public void release(int quantity) {
        requireReserved(quantity);
        reserved -= quantity;
        available += quantity;
    }

    /** Payment succeeded: reserved stock is now sold. */
    public void commit(int quantity) {
        requireReserved(quantity);
        reserved -= quantity;
    }

    public void restock(int newAvailable, BigDecimal newPrice) {
        this.available = newAvailable;
        this.unitPrice = newPrice;
    }

    private void requireReserved(int quantity) {
        if (quantity <= 0 || quantity > reserved) {
            throw new IllegalStateException("Invalid quantity " + quantity + " for " + sku + " (reserved " + reserved + ")");
        }
    }

    public String getSku() { return sku; }
    public int getAvailable() { return available; }
    public int getReserved() { return reserved; }
    public BigDecimal getUnitPrice() { return unitPrice; }
}
