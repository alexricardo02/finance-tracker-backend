package com.example.dataTransferObjects;

import java.math.BigDecimal;
import java.util.List;

public record SummaryResponseDTO(
        String primaryCurrency,
        BigDecimal totalIncome,
        BigDecimal totalExpense,
        BigDecimal balance,
        List<CategoryTotal> incomeByCategory,
        List<CategoryTotal> expenseByCategory,
        List<PaymentMethodTotal> expenseByPaymentMethod,
        List<MonthTotal> monthly,
        List<DayTotal> daily) {

    public record CategoryTotal(String category, BigDecimal total) {}

    public record PaymentMethodTotal(String paymentMethod, BigDecimal total) {}

    public record MonthTotal(String month, BigDecimal income, BigDecimal expense) {}

    public record DayTotal(String date, BigDecimal income, BigDecimal expense) {}
}
