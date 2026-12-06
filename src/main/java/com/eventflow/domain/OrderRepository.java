package com.eventflow.domain;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;

public interface OrderRepository extends JpaRepository<Order, UUID> {

    @EntityGraph(attributePaths = "items")
    Optional<Order> findWithItemsById(UUID id);

    @EntityGraph(attributePaths = "items")
    Optional<Order> findByCustomerIdAndIdempotencyKey(String customerId, String idempotencyKey);

    // No fetch join here: LIMIT + collection fetch would paginate in memory. Items are batch-loaded lazily instead.
    List<Order> findTop50ByCustomerIdOrderByCreatedAtDesc(String customerId);

    List<Order> findTop100ByStatusAndUpdatedAtBefore(OrderStatus status, Instant cutoff);
}
