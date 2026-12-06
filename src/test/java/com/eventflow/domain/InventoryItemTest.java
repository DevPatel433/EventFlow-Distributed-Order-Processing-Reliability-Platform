package com.eventflow.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import org.junit.jupiter.api.Test;

class InventoryItemTest {

    private InventoryItem item(int available) {
        return new InventoryItem("SKU", available, new BigDecimal("9.99"));
    }

    @Test
    void reserveMovesStockFromAvailableToReserved() {
        var i = item(10);
        i.reserve(3);
        assertThat(i.getAvailable()).isEqualTo(7);
        assertThat(i.getReserved()).isEqualTo(3);
    }

    @Test
    void cannotReserveMoreThanAvailable() {
        var i = item(2);
        assertThat(i.canReserve(3)).isFalse();
        assertThatThrownBy(() -> i.reserve(3)).isInstanceOf(IllegalStateException.class);
        assertThat(i.getAvailable()).isEqualTo(2);
    }

    @Test
    void releaseReturnsStock() {
        var i = item(5);
        i.reserve(4);
        i.release(4);
        assertThat(i.getAvailable()).isEqualTo(5);
        assertThat(i.getReserved()).isZero();
    }

    @Test
    void commitConsumesReservation() {
        var i = item(5);
        i.reserve(4);
        i.commit(4);
        assertThat(i.getAvailable()).isEqualTo(1);
        assertThat(i.getReserved()).isZero();
    }

    @Test
    void cannotReleaseOrCommitMoreThanReserved() {
        var i = item(5);
        i.reserve(1);
        assertThatThrownBy(() -> i.release(2)).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> i.commit(2)).isInstanceOf(IllegalStateException.class);
    }
}
