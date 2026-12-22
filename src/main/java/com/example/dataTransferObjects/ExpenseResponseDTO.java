package com.example.dataTransferObjects;
import com.example.models.PaymentMethod;
import com.fasterxml.jackson.annotation.JsonFormat;

import jakarta.validation.constraints.NotNull;

import java.math.BigDecimal;
import java.time.LocalDate;

public class ExpenseResponseDTO {

	private Integer id;
	private BigDecimal amount;
	private String currency;
	@JsonFormat(pattern = "yyyy-MM-dd")
	private LocalDate date;
	private Integer categoryId;
	private String categoryName;
	private String description;
	@NotNull(message = "Payment method is mandatory")
    private PaymentMethod paymentMethod;
	private Integer userId;
	private BigDecimal amountPrimaryCurrency;
	private String primaryCurrency;

	public ExpenseResponseDTO() {
		super();
	}

	public BigDecimal getAmountPrimaryCurrency() { return amountPrimaryCurrency; }
	public void setAmountPrimaryCurrency(BigDecimal amountPrimaryCurrency) { this.amountPrimaryCurrency = amountPrimaryCurrency; }
	public String getPrimaryCurrency() { return primaryCurrency; }
	public void setPrimaryCurrency(String primaryCurrency) { this.primaryCurrency = primaryCurrency; }
	
	public Integer getCategoryId() {
		return categoryId;
	}

	public void setCategoryId(Integer categoryId) {
		this.categoryId = categoryId;
	}

	public String getCurrency() {
		return currency;
	}

	public void setCurrency(String currency) {
		this.currency = currency;
	}

	public Integer getUserId() {
		return userId;
	}

	public void setUserId(Integer userId) {
		this.userId = userId;
	}

	public Integer getId() {
		return id;
	}

	public void setId(Integer id) {
		this.id = id;
	}

	public BigDecimal getAmount() {
		return amount;
	}

	public void setAmount(BigDecimal amount) {
		this.amount = amount;
	}

	public LocalDate getDate() {
		return date;
	}

	public void setDate(LocalDate date) {
		this.date = date;
	}

	public String getDescription() {
		return description;
	}

	public void setDescription(String description) {
		this.description = description;
	}

	public String getCategoryName() {
		return categoryName;
	}

	public void setCategoryName(String categoryName) {
		this.categoryName = categoryName;
	}

	public PaymentMethod getPaymentMethod() {
		return paymentMethod;
	}

	public void setPaymentMethod(PaymentMethod paymentMethod) {
		this.paymentMethod = paymentMethod;
	}
	
	

}
