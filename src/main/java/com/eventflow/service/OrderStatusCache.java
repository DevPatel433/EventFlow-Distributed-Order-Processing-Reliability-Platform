package com.eventflow.service;

import com.eventflow.api.OrderResponse;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Duration;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * Read-through cache for order status polling. Redis is an optimisation, never a dependency: every
 * Redis failure is swallowed and the caller falls back to PostgreSQL. Entries expire after 30s, which
 * also bounds staleness if a read races an eviction.
 */
@Component
public class OrderStatusCache {

    private static final Logger log = LoggerFactory.getLogger(OrderStatusCache.class);
    private static final Duration TTL = Duration.ofSeconds(30);

    private final StringRedisTemplate redis;
    private final ObjectMapper mapper;

    public OrderStatusCache(StringRedisTemplate redis, ObjectMapper mapper) {
        this.redis = redis;
        this.mapper = mapper;
    }

    public Optional<OrderResponse> get(UUID id) {
        try {
            String json = redis.opsForValue().get(key(id));
            return json == null ? Optional.empty() : Optional.of(mapper.readValue(json, OrderResponse.class));
        } catch (Exception e) {
            log.debug("Cache read failed for {}: {}", id, e.toString());
            return Optional.empty();
        }
    }

    public void put(OrderResponse response) {
        try {
            redis.opsForValue().set(key(response.id()), mapper.writeValueAsString(response), TTL);
        } catch (Exception e) {
            log.debug("Cache write failed: {}", e.toString());
        }
    }

    /** Evicts once the surrounding DB transaction commits, so readers never re-cache pre-commit state. */
    public void evictAfterCommit(UUID id) {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    evict(id);
                }
            });
        } else {
            evict(id);
        }
    }

    private void evict(UUID id) {
        try {
            redis.delete(key(id));
        } catch (Exception e) {
            log.debug("Cache evict failed for {}: {}", id, e.toString());
        }
    }

    private static String key(UUID id) {
        return "eventflow:order:" + id;
    }
}
