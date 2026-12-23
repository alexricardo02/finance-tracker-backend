package com.example.integration;

import com.fasterxml.jackson.databind.JsonNode;
import io.github.bucket4j.BucketConfiguration;
import io.github.bucket4j.distributed.proxy.ProxyManager;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.ResponseEntity;
import org.testcontainers.containers.GenericContainer;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

class DependencyOutageIT extends AbstractApiIntegrationTest {

    private static final Map<String, Object> CREDENTIALS = Map.of("username", "nobody", "password", PASSWORD);

    @Autowired private ProxyManager<byte[]> rateLimitBuckets;

    // The containers are shared by every IT, so they are started again even when the body fails, and the test
    // only ends once all the clients of the application have reconnected.
    private void whileStopped(GenericContainer<?> container, Runnable body) {
        try {
            container.getDockerClient().stopContainerCmd(container.getContainerId()).withTimeout(10).exec();
            body.run();
        } finally {
            container.getDockerClient().startContainerCmd(container.getContainerId()).exec();
            awaitRecovery();
        }
    }

    private void awaitRecovery() {
        awaitWorking(() -> jdbc.queryForObject("SELECT 1", Integer.class) == 1);
        awaitWorking(() -> redisTemplate.hasKey("probe") != null);
        awaitWorking(() -> rateLimitBuckets.builder().build("probe".getBytes(), () -> BucketConfiguration.builder()
                .addLimit(limit -> limit.capacity(1000).refillGreedy(1000, Duration.ofSeconds(1))).build()).tryConsume(1));
    }

    private void awaitWorking(Callable<Boolean> probe) {
        await().atMost(Duration.ofSeconds(60)).ignoreExceptions().until(probe);
    }

    // Sent together because each one waits for a timeout. Bounded, because a request that hangs would
    // otherwise keep the container from being started again.
    @SafeVarargs
    private List<ResponseEntity<String>> together(Supplier<ResponseEntity<String>>... requests) {
        return List.of(requests).stream()
                .map(request -> CompletableFuture.supplyAsync(request).orTimeout(30, TimeUnit.SECONDS)).toList().stream()
                .map(CompletableFuture::join).toList();
    }

    private void assertUnavailable(ResponseEntity<String> response) {
        assertErrorShape(response, 503);
        assertThat(response.getHeaders().getFirst(HttpHeaders.RETRY_AFTER)).isEqualTo("30");
        assertThat(json(response).get("message").asText()).isEqualTo("Service temporarily unavailable");
        assertThat(response.getBody()).doesNotContainIgnoringCase("redis").doesNotContainIgnoringCase("postgres")
                .doesNotContainIgnoringCase("hikari").doesNotContainIgnoringCase("lettuce");
    }

    @Test
    void redisStopped_publicAndAuthenticatedEndpoints_return503AndNothingGetsThrough() {
        ApiUser user = newUser();
        int salary = globalCategoryId("Salary");
        Map<String, Object> income = Map.of("amount", 10, "currency", "USD", "date", TX_DATE,
                "categoryId", salary, "paymentMethod", "CASH");

        whileStopped(REDIS, () -> together(
                () -> login(user.username(), PASSWORD),
                () -> call(HttpMethod.GET, "/api/settings", user, null),
                () -> call(HttpMethod.POST, "/api/incomes", user, income)
        ).forEach(this::assertUnavailable));

        assertThat(jdbc.queryForObject("SELECT count(*) FROM incomes WHERE user_id = ?", Integer.class, user.id())).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM refresh_tokens WHERE user_id = ?", Integer.class, user.id())).isZero();
        assertThat(call(HttpMethod.GET, "/api/settings", user, null).getStatusCode().value()).isEqualTo(200);
    }

    @Test
    void postgresStopped_publicAndAuthenticatedEndpoints_return503() {
        ApiUser user = newUser();

        whileStopped(POSTGRES, () -> together(
                () -> login(user.username(), PASSWORD),
                () -> call(HttpMethod.GET, "/api/settings", user, null),
                () -> call(HttpMethod.POST, "/api/users/refresh", null, null, Map.of(HttpHeaders.COOKIE, "refresh_token=x"))
        ).forEach(this::assertUnavailable));

        assertThat(call(HttpMethod.GET, "/api/settings", user, null).getStatusCode().value()).isEqualTo(200);
    }

    @Test
    void logout_redisStopped_endsTheSessionAndClearsTheCookiesButReportsTheFailure() {
        ApiUser user = newUser();
        ResponseEntity<String> login = login(user.username(), PASSWORD);
        String cookies = "auth_token=" + cookieValue(login, "auth_token")
                + "; refresh_token=" + cookieValue(login, "refresh_token");

        whileStopped(REDIS, () -> {
            ResponseEntity<String> response = together(() -> call(HttpMethod.POST, "/api/users/logout", null, null,
                    Map.of(HttpHeaders.COOKIE, cookies))).get(0);

            assertUnavailable(response);
            assertThat(response.getHeaders().get(HttpHeaders.SET_COOKIE)).hasSize(2)
                    .anySatisfy(cookie -> assertThat(cookie).startsWith("auth_token=;").contains("Max-Age=0"))
                    .anySatisfy(cookie -> assertThat(cookie).startsWith("refresh_token=;").contains("Max-Age=0"));
        });

        assertThat(jdbc.queryForObject("SELECT count(*) FROM refresh_tokens WHERE user_id = ?", Integer.class, user.id())).isZero();
    }

    // Upstash reports an exhausted quota as a command error on a healthy connection. A Redis out of memory does the same.
    @Test
    void redisRefusesWrites_rateLimitedEndpoint_returns503() throws Exception {
        try {
            assertThat(REDIS.execInContainer("redis-cli", "CONFIG", "SET", "maxmemory", "1").getStdout()).contains("OK");

            assertUnavailable(call(HttpMethod.POST, "/api/users/login", null, CREDENTIALS));
        } finally {
            REDIS.execInContainer("redis-cli", "CONFIG", "SET", "maxmemory", "0");
        }

        JsonNode body = json(call(HttpMethod.POST, "/api/users/login", null, CREDENTIALS));
        assertThat(body.get("httpCode").asInt()).isEqualTo(401);
    }
}
