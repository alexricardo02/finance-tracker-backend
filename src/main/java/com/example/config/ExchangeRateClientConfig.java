package com.example.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

import java.net.http.HttpClient;
import java.time.Duration;

@Configuration
public class ExchangeRateClientConfig {

    @Value("${app.exchange-rate.connect-timeout:2s}")
    private Duration connectTimeout = Duration.ofSeconds(2);

    @Value("${app.exchange-rate.read-timeout:3s}")
    private Duration readTimeout = Duration.ofSeconds(3);

    @Bean
    public RestClient dolarApiClient() {
        return client("https://dolarapi.com");
    }

    @Bean
    public RestClient frankfurterClient() {
        return client("https://api.frankfurter.dev");
    }

    // These calls run while the user is saving a transaction, so a provider that hangs must not hold the request.
    private RestClient client(String baseUrl) {
        JdkClientHttpRequestFactory requestFactory = new JdkClientHttpRequestFactory(
                HttpClient.newBuilder().connectTimeout(connectTimeout).build());
        requestFactory.setReadTimeout(readTimeout);
        return RestClient.builder().baseUrl(baseUrl).requestFactory(requestFactory).build();
    }
}