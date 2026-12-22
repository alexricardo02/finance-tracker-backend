package com.example.service;

import java.math.BigDecimal;
import java.math.RoundingMode;

public final class Money {

    // Same scale as the numeric(24,4) amount columns.
    private static final int SCALE = 4;

    private Money() {
    }

    // valueOf uses the shortest decimal form of the rate (0.9), new BigDecimal(double) its binary expansion.
    public static BigDecimal convert(BigDecimal amount, double rate) {
        return amount.multiply(BigDecimal.valueOf(rate)).setScale(SCALE, RoundingMode.HALF_UP);
    }

    // One decimal is kept so that whole amounts still read "100.0", as they did when amounts were doubles.
    public static BigDecimal withoutPadding(BigDecimal amount) {
        if (amount == null) {
            return null;
        }
        BigDecimal stripped = amount.stripTrailingZeros();
        return stripped.scale() < 1 ? stripped.setScale(1) : stripped;
    }
}
