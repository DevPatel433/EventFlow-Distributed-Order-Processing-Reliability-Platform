package com.eventflow.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.eventflow.api.OrderResponse;
import com.eventflow.domain.OrderStatus;
import java.math.BigDecimal;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.containers.localstack.LocalStackContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;

/**
 * End-to-end tests against real PostgreSQL, Redis and SQS (LocalStack). They assert the system's
 * reliability guarantees rather than implementation details.
 */
@Testcontainers
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class EventFlowIT {

    @Container
    static final PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine");

    @Container
    static final LocalStackContainer localstack =
            new LocalStackContainer(DockerImageName.parse("localstack/localstack:3.8")).withServices(LocalStackContainer.Service.SQS);

    @Container
    static final GenericContainer<?> redis = new GenericContainer<>("redis:7-alpine").withExposedPorts(6379);

    @DynamicPropertySource
    static void props(DynamicPropertyRegistry r) {
        r.add("spring.datasource.url", postgres::getJdbcUrl);
        r.add("spring.datasource.username", postgres::getUsername);
        r.add("spring.datasource.password", postgres::getPassword);
        r.add("spring.data.redis.host", redis::getHost);
        r.add("spring.data.redis.port", () -> redis.getMappedPort(6379));
        r.add("eventflow.aws.endpoint", () -> localstack.getEndpoint().toString());
        r.add("eventflow.aws.region", localstack::getRegion);
        r.add("eventflow.sqs.wait-seconds", () -> 1);
        r.add("eventflow.sqs.retry-base-delay", () -> "1s");
        r.add("eventflow.sqs.retry-max-delay", () -> "2s");
        r.add("eventflow.sqs.visibility-timeout-seconds", () -> 5);
        r.add("eventflow.outbox.poll-interval-ms", () -> 100);
        r.add("eventflow.payment.decline-rate", () -> 0.0);
        r.add("tracing.enabled", () -> false);
        r.add("management.tracing.enabled", () -> false);
    }

    @Autowired TestRestTemplate rest;
    @Autowired JdbcTemplate jdbc;

    private static final String ALICE = "alice-dev-password";
    private static final String ADMIN = "admin-dev-password";

    @AfterEach
    void resetChaos() {
        admin().exchange("/api/v1/admin/chaos", HttpMethod.PUT,
                json(Map.of("declineRate", 0.0, "transientErrorRate", 0.0)), Map.class);
    }

    // ---------------------------------------------------------------- scenarios

    @Test
    void happyPath_orderIsConfirmedAndStockIsSold() {
        String sku = stock(10, "5.00");
        OrderResponse created = placeOrder("alice", ALICE, uniqueKey(), sku, 2).getBody();

        assertThat(created.status()).isEqualTo(OrderStatus.PENDING);
        assertThat(created.totalAmount()).isEqualByComparingTo("10.00");

        awaitStatus(created.id(), OrderStatus.CONFIRMED);
        awaitInventory(sku, 8, 0); // reservation committed: available 10-2, nothing left reserved
        assertThat(jdbc.queryForObject("select count(*) from notifications where order_id = ?", Integer.class, created.id()))
                .isGreaterThanOrEqualTo(1);
    }

    @Test
    void duplicateSubmission_createsExactlyOneOrder() {
        String sku = stock(10, "1.00");
        String key = uniqueKey();

        ResponseEntity<OrderResponse> first = placeOrder("alice", ALICE, key, sku, 1);
        ResponseEntity<OrderResponse> second = placeOrder("alice", ALICE, key, sku, 1);

        assertThat(first.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(second.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(second.getHeaders().getFirst("Idempotent-Replayed")).isEqualTo("true");
        assertThat(second.getBody().id()).isEqualTo(first.getBody().id());
        assertThat(jdbc.queryForObject("select count(*) from orders where idempotency_key = ?", Integer.class, key)).isEqualTo(1);

        awaitStatus(first.getBody().id(), OrderStatus.CONFIRMED);
        awaitInventory(sku, 9, 0); // only one unit sold
    }

    @Test
    void concurrentDuplicateSubmissions_createExactlyOneOrder() throws Exception {
        String sku = stock(100, "1.00");
        String key = uniqueKey();
        int callers = 8;
        ExecutorService pool = Executors.newFixedThreadPool(callers);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<ResponseEntity<OrderResponse>>> futures = new ArrayList<>();
        for (int i = 0; i < callers; i++) {
            futures.add(pool.submit((Callable<ResponseEntity<OrderResponse>>) () -> {
                start.await();
                return placeOrder("alice", ALICE, key, sku, 1);
            }));
        }
        start.countDown();
        List<UUID> ids = new ArrayList<>();
        for (var f : futures) {
            ResponseEntity<OrderResponse> response = f.get();
            assertThat(response.getStatusCode().is2xxSuccessful()).isTrue();
            ids.add(response.getBody().id());
        }
        pool.shutdown();

        assertThat(ids).allMatch(id -> id.equals(ids.get(0)));
        assertThat(jdbc.queryForObject("select count(*) from orders where idempotency_key = ?", Integer.class, key)).isEqualTo(1);
    }

    @Test
    void sameKeyWithDifferentBody_isRejected() {
        String sku = stock(10, "1.00");
        String key = uniqueKey();
        placeOrder("alice", ALICE, key, sku, 1);
        ResponseEntity<String> conflict = rest.withBasicAuth("alice", ALICE).exchange("/api/v1/orders", HttpMethod.POST,
                orderEntity(key, sku, 2), String.class);
        assertThat(conflict.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
    }

    @Test
    void neverOversells_underConcurrentDemand() throws Exception {
        int stock = 5;
        int buyers = 12;
        String sku = stock(stock, "2.00");

        ExecutorService pool = Executors.newFixedThreadPool(buyers);
        List<Future<OrderResponse>> futures = new ArrayList<>();
        for (int i = 0; i < buyers; i++) {
            futures.add(pool.submit(() -> placeOrder("alice", ALICE, uniqueKey(), sku, 1).getBody()));
        }
        List<UUID> ids = new ArrayList<>();
        for (var f : futures) ids.add(f.get().id());
        pool.shutdown();

        await().atMost(Duration.ofSeconds(60)).untilAsserted(() -> {
            Integer terminal = jdbc.queryForObject("""
                    select count(*) from orders o join order_items i on i.order_id = o.id
                    where i.sku = ? and o.status in ('CONFIRMED','REJECTED','PAYMENT_FAILED')
                    """, Integer.class, sku);
            assertThat(terminal).isEqualTo(buyers);
        });

        Integer confirmed = jdbc.queryForObject("""
                select count(*) from orders o join order_items i on i.order_id = o.id
                where i.sku = ? and o.status = 'CONFIRMED'""", Integer.class, sku);
        Integer rejected = jdbc.queryForObject("""
                select count(*) from orders o join order_items i on i.order_id = o.id
                where i.sku = ? and o.status = 'REJECTED'""", Integer.class, sku);
        assertThat(confirmed).isEqualTo(stock);          // exactly the stock was sold...
        assertThat(rejected).isEqualTo(buyers - stock);  // ...and everyone else was told no
        awaitInventory(sku, 0, 0);
    }

    @Test
    void outOfStock_isRejectedWithReason() {
        String sku = stock(1, "3.00");
        OrderResponse created = placeOrder("alice", ALICE, uniqueKey(), sku, 5).getBody();
        awaitStatus(created.id(), OrderStatus.REJECTED);
        OrderResponse rejected = getOrder("alice", ALICE, created.id()).getBody();
        assertThat(rejected.failureReason()).contains(sku);
        awaitInventory(sku, 1, 0); // nothing was reserved
    }

    @Test
    void failedPayment_cancelsOrderAndReleasesStock() {
        admin().exchange("/api/v1/admin/chaos", HttpMethod.PUT,
                json(Map.of("declineRate", 1.0, "transientErrorRate", 0.0)), Map.class);
        String sku = stock(10, "4.00");

        OrderResponse created = placeOrder("alice", ALICE, uniqueKey(), sku, 3).getBody();

        awaitStatus(created.id(), OrderStatus.PAYMENT_FAILED);
        awaitInventory(sku, 10, 0); // compensation: reserved stock returned
    }

    @Test
    void transientGatewayFailures_areRetriedUntilTheOrderCompletes() {
        admin().exchange("/api/v1/admin/chaos", HttpMethod.PUT,
                json(Map.of("declineRate", 0.0, "transientErrorRate", 0.7)), Map.class);
        String sku = stock(10, "4.00");

        OrderResponse created = placeOrder("alice", ALICE, uniqueKey(), sku, 1).getBody();

        // 70% of gateway calls fail, yet no order is lost: SQS redelivers with backoff.
        awaitStatus(created.id(), OrderStatus.CONFIRMED, Duration.ofSeconds(90));
    }

    @Test
    void customersCannotReadEachOthersOrders() {
        String sku = stock(10, "1.00");
        OrderResponse created = placeOrder("alice", ALICE, uniqueKey(), sku, 1).getBody();
        ResponseEntity<String> asBob = rest.withBasicAuth("bob", "bob-dev-password")
                .getForEntity("/api/v1/orders/" + created.id(), String.class);
        assertThat(asBob.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
    }

    @Test
    void unauthenticatedAndUnauthorisedRequestsAreRefused() {
        assertThat(rest.getForEntity("/api/v1/orders", String.class).getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        ResponseEntity<String> asCustomer = rest.withBasicAuth("alice", ALICE).exchange("/api/v1/inventory/X",
                HttpMethod.PUT, json(Map.of("available", 1, "unitPrice", "1.00")), String.class);
        assertThat(asCustomer.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
    }

    @Test
    void validationErrors_return400() {
        ResponseEntity<String> r = rest.withBasicAuth("alice", ALICE).exchange("/api/v1/orders", HttpMethod.POST,
                new HttpEntity<>("{\"items\":[]}", headers(uniqueKey())), String.class);
        assertThat(r.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
    }

    @Test
    void unknownSku_returns422() {
        ResponseEntity<String> r = rest.withBasicAuth("alice", ALICE).exchange("/api/v1/orders", HttpMethod.POST,
                orderEntity(uniqueKey(), "NO-SUCH-SKU-" + UUID.randomUUID(), 1), String.class);
        assertThat(r.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
    }

    @Test
    void outboxDrains_andHealthIsUp() {
        stock(1, "1.00");
        await().atMost(Duration.ofSeconds(20)).untilAsserted(() ->
                assertThat(jdbc.queryForObject("select count(*) from outbox_events where published_at is null", Integer.class)).isZero());
        assertThat(rest.getForEntity("/actuator/health/readiness", String.class).getStatusCode()).isEqualTo(HttpStatus.OK);
    }

    // ---------------------------------------------------------------- helpers

    private TestRestTemplate admin() {
        return rest.withBasicAuth("admin", ADMIN);
    }

    private String stock(int available, String price) {
        String sku = "SKU-" + UUID.randomUUID().toString().substring(0, 8);
        ResponseEntity<String> r = admin().exchange("/api/v1/inventory/" + sku, HttpMethod.PUT,
                json(Map.of("available", available, "unitPrice", price)), String.class);
        assertThat(r.getStatusCode()).isEqualTo(HttpStatus.OK);
        return sku;
    }

    private ResponseEntity<OrderResponse> placeOrder(String user, String pw, String key, String sku, int qty) {
        return rest.withBasicAuth(user, pw).exchange("/api/v1/orders", HttpMethod.POST, orderEntity(key, sku, qty), OrderResponse.class);
    }

    private ResponseEntity<OrderResponse> getOrder(String user, String pw, UUID id) {
        return rest.withBasicAuth(user, pw).getForEntity("/api/v1/orders/" + id, OrderResponse.class);
    }

    private HttpEntity<Map<String, Object>> orderEntity(String key, String sku, int qty) {
        return new HttpEntity<>(Map.of("items", List.of(Map.of("sku", sku, "quantity", qty))), headers(key));
    }

    private HttpEntity<Map<String, Object>> json(Map<String, Object> body) {
        return new HttpEntity<>(body, headers(null));
    }

    private HttpHeaders headers(String idempotencyKey) {
        HttpHeaders h = new HttpHeaders();
        h.setContentType(MediaType.APPLICATION_JSON);
        if (idempotencyKey != null) h.set("Idempotency-Key", idempotencyKey);
        return h;
    }

    private static String uniqueKey() {
        return "key-" + UUID.randomUUID();
    }

    private void awaitStatus(UUID id, OrderStatus expected) {
        awaitStatus(id, expected, Duration.ofSeconds(30));
    }

    private void awaitStatus(UUID id, OrderStatus expected, Duration timeout) {
        await().atMost(timeout).pollInterval(Duration.ofMillis(200)).untilAsserted(() ->
                assertThat(jdbc.queryForObject("select status from orders where id = ?", String.class, id)).isEqualTo(expected.name()));
    }

    private void awaitInventory(String sku, int available, int reserved) {
        await().atMost(Duration.ofSeconds(30)).pollInterval(Duration.ofMillis(200)).untilAsserted(() -> {
            Map<String, Object> row = jdbc.queryForMap("select available, reserved from inventory where sku = ?", sku);
            assertThat(((Number) row.get("available")).intValue()).isEqualTo(available);
            assertThat(((Number) row.get("reserved")).intValue()).isEqualTo(reserved);
        });
    }
}
