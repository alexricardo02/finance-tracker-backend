package com.example.dataTransferObjects;

import com.example.validation.SupportedCurrency;
import com.example.models.PaymentMethod;
import com.fasterxml.jackson.annotation.JsonFormat;
import jakarta.validation.constraints.*;

import java.math.BigDecimal;
import java.time.LocalDate;

public class TransactionImportRowDTO {

    @NotBlank
    @Pattern(regexp = "income|expense", message = "kind must be 'income' or 'expense'")
    private String kind;

    @NotNull @Positive
    @DecimalMax(value = "1000000000000", message = "Amount is too large")
    @Digits(integer = 20, fraction = 4, message = "Amount must have at most 4 decimal places")
    private BigDecimal amount;

    @NotBlank
    @SupportedCurrency
    private String currency;

    @NotNull
    @JsonFormat(pattern = "yyyy-MM-dd")
    private LocalDate date;

    @NotBlank
    @Size(max = 100, message = "Category name must be at most 100 characters")
    private String categoryName;

    @Size(max = 255, message = "Description must be at most 255 characters")
    private String description;

    private PaymentMethod paymentMethod = PaymentMethod.OTHER;

    public String getKind() { return kind; }
    public void setKind(String kind) { this.kind = kind; }
    public BigDecimal getAmount() { return amount; }
    public void setAmount(BigDecimal amount) { this.amount = amount; }
    public String getCurrency() { return currency; }
    public void setCurrency(String currency) { this.currency = currency; }
    public LocalDate getDate() { return date; }
    public void setDate(LocalDate date) { this.date = date; }
    public String getCategoryName() { return categoryName; }
    public void setCategoryName(String categoryName) { this.categoryName = categoryName; }
    public String getDescription() { return description; }
    public void setDescription(String description) { this.description = description; }
    public PaymentMethod getPaymentMethod() { return paymentMethod; }
    public void setPaymentMethod(PaymentMethod paymentMethod) { this.paymentMethod = paymentMethod; }
}