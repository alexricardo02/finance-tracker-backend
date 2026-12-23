package com.example.config;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.core.WireMockConfiguration;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import java.time.Duration;

import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

class ExchangeRateClientConfigTest {

    private final ExchangeRateClientConfig config = new ExchangeRateClientConfig();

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

    // The headers arrive at once here, so a limit that only covered them would never trigger.
    @Test
    void fxClients_bodyThatNeverFinishes_isCutOffByTheReadTimeout() {
        WireMockServer slowProvider = new WireMockServer(WireMockConfiguration.options().dynamicPort());
        slowProvider.start();
        try {
            slowProvider.stubFor(get("/slow").willReturn(okJson("{\"venta\": 1000.0}").withChunkedDribbleDelay(10, 8000)));
            ReflectionTestUtils.setField(config, "readTimeout", Duration.ofMillis(300));
            RestClient client = config.dolarApiClient().mutate().baseUrl(slowProvider.baseUrl()).build();

            assertTimeoutPreemptively(Duration.ofSeconds(5), () ->
                    assertThatThrownBy(() -> client.get().uri("/slow").retrieve().body(String.class))
                            .isInstanceOf(RestClientException.class));
        } finally {
            slowProvider.stop();
        }
    }
}
