package com.example.service;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.math.BigDecimal;

import static org.assertj.core.api.Assertions.assertThat;

class MoneyTest {

    @ParameterizedTest
    @CsvSource({
            "0.1, 1.0, 0.1000",
            "100, 0.9, 90.0000",
            "0.00025, 1.0, 0.0003",
            "0.00024, 1.0, 0.0002",
            "33.3333, 1.17, 39.0000",
            "1000000000000, 1450.5, 1450500000000000.0000"})
    void convert_multipliesExactlyAndRoundsHalfUpToFourDecimals(BigDecimal amount, double rate, BigDecimal expected) {
        assertThat(Money.convert(amount, rate)).isEqualTo(expected);
    }

    @ParameterizedTest
    @CsvSource({
            "100.0000, 100.0", "100, 100.0", "1E+3, 1000.0", "0.0000, 0.0", "0, 0.0",
            "12.3400, 12.34", "0.0001, 0.0001", "123456789012.3456, 123456789012.3456"})
    void withoutPadding_dropsTrailingZerosButKeepsOneDecimal(BigDecimal amount, String expected) {
        assertThat(Money.withoutPadding(amount)).hasToString(expected);
    }

    @Test
    void withoutPadding_null_returnsNull() {
        assertThat(Money.withoutPadding(null)).isNull();
    }
}
