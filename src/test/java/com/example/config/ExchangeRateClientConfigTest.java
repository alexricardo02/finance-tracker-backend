package com.example.config;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.client.ClientHttpResponse;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.client.RestClient;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

class ExchangeRateClientConfigTest {

    private static final Duration LIMIT = Duration.ofMillis(300);

    private final ExchangeRateClientConfig config = new ExchangeRateClientConfig();
    private final ExecutorService providerThreads = Executors.newCachedThreadPool();
    private HttpServer provider;

    @BeforeEach
    void startProvider() throws IOException {
        provider = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        provider.setExecutor(providerThreads);
        provider.createContext("/no-headers", exchange -> hang());
        provider.createContext("/no-end", exchange -> {
            exchange.sendResponseHeaders(200, 0);
            exchange.getResponseBody().write('{');
            exchange.getResponseBody().flush();
            hang();
        });
        provider.start();
    }

    @AfterEach
    void stopProvider() {
        providerThreads.shutdownNow();
        provider.stop(0);
    }

    private static void hang() {
        try {
            new CountDownLatch(1).await();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private Object readTimeoutOf(RestClient client) {
        Object requestFactory = ReflectionTestUtils.getField(client, "clientRequestFactory");
        return ReflectionTestUtils.getField(requestFactory, "readTimeout");
    }

    @Test
    void fxClients_haveAReadTimeout() {
        assertThat(readTimeoutOf(config.dolarApiClient())).isNotNull();
        assertThat(readTimeoutOf(config.frankfurterClient())).isNotNull();
    }

    @Test
    void fxClients_defaultTimeouts_leaveTimeForASlowAnswer() {
        assertThat(readTimeoutOf(config.dolarApiClient())).isEqualTo(Duration.ofSeconds(3));
        assertThat(readTimeoutOf(config.frankfurterClient())).isEqualTo(Duration.ofSeconds(3));
    }

    // This provider never finishes an answer, so only the limit can end a call. How the call ends is not checked:
    // depending on the moment, the HTTP client reports the same timeout with different exceptions.
    private RestClient clientOfAHangingProvider(Duration limit, Runnable onHeaders) {
        ReflectionTestUtils.setField(config, "readTimeout", limit);
        return config.dolarApiClient().mutate()
                .baseUrl("http://localhost:" + provider.getAddress().getPort())
                .requestInterceptor((request, body, execution) -> {
                    ClientHttpResponse response = execution.execute(request, body);
                    onHeaders.run();
                    return response;
                })
                .build();
    }

    private void assertCutOff(RestClient client, String path, Duration limit) {
        long start = System.nanoTime();
        assertTimeoutPreemptively(Duration.ofSeconds(60), () ->
                assertThatThrownBy(() -> client.get().uri(path).retrieve().body(String.class)));
        // Anything faster would be another failure, such as a refused connection
        assertThat(Duration.ofNanos(System.nanoTime() - start)).isGreaterThanOrEqualTo(limit);
    }

    @Test
    void fxClients_headersThatNeverArrive_areCutOffByTheReadTimeout() {
        assertCutOff(clientOfAHangingProvider(LIMIT, () -> { }), "/no-headers", LIMIT);
    }

    // On a slow machine the limit can pass before the headers arrive, which is the case above. It then grows
    // until a call gets as far as the body.
    @Test
    void fxClients_bodyThatNeverFinishes_isCutOffByTheReadTimeout() {
        AtomicBoolean headersArrived = new AtomicBoolean();
        for (Duration limit = LIMIT; !headersArrived.get(); limit = limit.multipliedBy(2)) {
            assertCutOff(clientOfAHangingProvider(limit, () -> headersArrived.set(true)), "/no-end", limit);
        }
    }
}
