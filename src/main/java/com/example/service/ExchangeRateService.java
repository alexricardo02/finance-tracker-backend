package com.example.service;

import com.example.dataTransferObjects.ExchangeRateResponseDTO;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Lazy;
import io.github.resilience4j.circuitbreaker.annotation.CircuitBreaker;
import io.github.resilience4j.retry.annotation.Retry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;
import org.springframework.web.server.ResponseStatusException;

import java.time.LocalDate;
import java.util.Map;

@Service
public class ExchangeRateService {

    private static final Logger log = LoggerFactory.getLogger(ExchangeRateService.class);
    private static final double FRANKFURTER_FALLBACK_RATE = 1.0;
    private final RestClient dolarApiClient;
    private final RestClient frankfurterClient;
    
    @Autowired
    @Lazy
    private ExchangeRateService self;
    
    @Autowired
        public ExchangeRateService(
                @org.springframework.beans.factory.annotation.Qualifier("dolarApiClient") RestClient dolarApiClient,
                @org.springframework.beans.factory.annotation.Qualifier("frankfurterClient") RestClient frankfurterClient) {
            this.dolarApiClient = dolarApiClient;
            this.frankfurterClient = frankfurterClient;
        }

    @Cacheable(value = "usd_ars_oficial", key = "'rate'")
    // The retry wraps the circuit breaker, so the fallback belongs to the retry. On the breaker it would turn
    // the first failure into a normal result and nothing would ever be retried.
    @CircuitBreaker(name = "exchangeRate")
    @Retry(name = "exchangeRate", fallbackMethod = "getOficialRateFallback")
    public ExchangeRateResponseDTO getOficialRate() {
        try {
            return dolarApiClient.get()
                    .uri("/v1/dolares/oficial")
                    .retrieve()
                    .body(ExchangeRateResponseDTO.class);
        } catch (Exception e) {
            log.error("Failed to fetch USD/ARS official rate", e);
            throw new RuntimeException("Exchange rate service unavailable");
        }
    }
    
 // Fallback: never return a 500; return a conservative placeholder rate instead.
    public ExchangeRateResponseDTO getOficialRateFallback(Throwable t) {
    	log.warn("Circuit breaker OPEN para DolarAPI. Usando fallback. Causa: {}", t.getMessage());
        ExchangeRateResponseDTO fallback = new ExchangeRateResponseDTO();
        fallback.setCompra(0.0);
        fallback.setVenta(0.0);
        fallback.setCasa("fallback");
        fallback.setFechaActualizacion("unavailable");
        return fallback;
    }

    /**
     * Units of toCurrency per 1 unit of fromCurrency, as of `date`.
     * Each transaction stores the rate of ITS OWN date so re-converting the
     * whole history later (e.g. on primary-currency change) stays accurate,
     * instead of applying today's rate to old transactions.
     */
    // Results of 1.0 are not cached because they may be the Frankfurter fallback, which would otherwise
    // outlive the outage. A real 1.0 rate only costs an extra lookup.
    @Cacheable(value = "fx_rate", key = "#fromCurrency + '_' + #toCurrency + '_' + #date", unless = "#result == 1.0")
    public double getConversionRate(String fromCurrency, String toCurrency, LocalDate date) {
        if (fromCurrency == null || toCurrency == null || fromCurrency.equalsIgnoreCase(toCurrency)) {
            return 1.0;
        }
        if ("ARS".equalsIgnoreCase(fromCurrency) || "ARS".equalsIgnoreCase(toCurrency)) {
            return getRateViaArsBridge(fromCurrency, toCurrency, date);
        }
        return self.getRateFromFrankfurter(fromCurrency, toCurrency, date);
    }

    // DolarAPI only exposes the CURRENT official rate (no historical endpoint),
    // an accepted limitation for ARS pairs specifically. Every other pair uses
    // Frankfurter's historical ECB data.
    private double getRateViaArsBridge(String fromCurrency, String toCurrency, LocalDate date) {
        Double venta = self.getOficialRate().getVenta();
        // A no-op rate is tolerable between hard currencies but would be off by about 1000x for ARS,
        // and the DolarAPI fallback's zero would store Infinity, so the conversion is refused instead.
        if (venta == null || venta <= 0) {
            throw exchangeRateUnavailable();
        }
        double arsPerUsd = venta;
        if ("ARS".equalsIgnoreCase(fromCurrency) && "USD".equalsIgnoreCase(toCurrency)) return 1.0 / arsPerUsd;
        if ("USD".equalsIgnoreCase(fromCurrency) && "ARS".equalsIgnoreCase(toCurrency)) return arsPerUsd;

        if ("ARS".equalsIgnoreCase(fromCurrency)) {
            double usdToTarget = requireRealRate(self.getRateFromFrankfurter("USD", toCurrency, date));
            return (1.0 / arsPerUsd) * usdToTarget;
        } else {
            double sourceToUsd = requireRealRate(self.getRateFromFrankfurter(fromCurrency, "USD", date));
            return sourceToUsd * arsPerUsd;
        }
    }

    private double requireRealRate(double rate) {
        if (rate == FRANKFURTER_FALLBACK_RATE) {
            throw exchangeRateUnavailable();
        }
        return rate;
    }

    private ResponseStatusException exchangeRateUnavailable() {
        return new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Exchange rate temporarily unavailable");
    }

    @CircuitBreaker(name = "exchangeRate")
    @Retry(name = "exchangeRate", fallbackMethod = "getRateFromFrankfurterFallback")
    @SuppressWarnings("unchecked")
    public double getRateFromFrankfurter(String fromCurrency, String toCurrency, LocalDate date) {
        try {
            String path = "/v1/" + date + "?base=" + fromCurrency + "&symbols=" + toCurrency;
            Map<String, Object> response = frankfurterClient.get().uri(path).retrieve().body(Map.class);
            Map<String, Object> rates = (Map<String, Object>) response.get("rates");
            return ((Number) rates.get(toCurrency)).doubleValue();
        } catch (Exception e) {
            log.error("Failed to fetch FX rate {} -> {} on {}", fromCurrency, toCurrency, date, e);
            throw new RuntimeException("Exchange rate service unavailable for " + fromCurrency + "->" + toCurrency);
        }
    }
    
	 // Fallback: use 1.0 (no-op conversion) so saving an income/expense is never blocked.
	 // Users prefer saving with an inaccurate rate over not being able to save at all.
	 public double getRateFromFrankfurterFallback(String fromCurrency, String toCurrency, LocalDate date, Throwable t) {
	     log.warn("Circuit breaker OPEN para Frankfurter ({} -> {}). Fallback = 1.0. Causa: {}",
	             fromCurrency, toCurrency, t.getMessage());
	     return FRANKFURTER_FALLBACK_RATE;
	 }
}