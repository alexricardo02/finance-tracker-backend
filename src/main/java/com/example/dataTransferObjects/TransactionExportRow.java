package com.example.dataTransferObjects;

import java.math.BigDecimal;
import java.time.LocalDate;

public class TransactionExportRow {
    private LocalDate date;
    private String kind;
    private String category;
    private String description;
    private String paymentMethod;
    private BigDecimal amount;
    private String currency;
    private BigDecimal amountPrimaryCurrency;
    private String primaryCurrency;

    public TransactionExportRow() {}

    public TransactionExportRow(LocalDate date, String kind, String category, String description,
                                 String paymentMethod, BigDecimal amount, String currency,
                                 BigDecimal amountPrimaryCurrency, String primaryCurrency) {
        this.date = date;
        this.kind = kind;
        this.category = category;
        this.description = description;
        this.paymentMethod = paymentMethod;
        this.amount = amount;
        this.currency = currency;
        this.amountPrimaryCurrency = amountPrimaryCurrency;
        this.primaryCurrency = primaryCurrency;
    }

    public LocalDate getDate() { return date; }
    public String getKind() { return kind; }
    public String getCategory() { return category; }
    public String getDescription() { return description; }
    public String getPaymentMethod() { return paymentMethod; }
    public BigDecimal getAmount() { return amount; }
    public String getCurrency() { return currency; }
    public BigDecimal getAmountPrimaryCurrency() { return amountPrimaryCurrency; }
    public String getPrimaryCurrency() { return primaryCurrency; }
}