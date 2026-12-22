package com.example.dataTransferObjects;

import java.math.BigDecimal;
import java.time.LocalDate;

import com.example.models.PaymentMethod;
import com.fasterxml.jackson.annotation.JsonFormat;

import jakarta.validation.constraints.NotNull;

public class IncomeResponseDTO {

	private Integer incomeId;
	private BigDecimal amount;
	private String currency;
	@JsonFormat(pattern = "yyyy-MM-dd")
	private LocalDate date;
	private Integer categoryId;
	private String categoryName;
	private Integer userId;
	private String description;
	private BigDecimal amountPrimaryCurrency;
	private String primaryCurrency;
	@NotNull(message = "Payment method is mandatory")
    private PaymentMethod paymentMethod;

	public static class IncomeUserDTO {
		private Integer userId;
		private String username;

		public Integer getUserId() {
			return userId;
		}

		public void setUserId(Integer userId) {
			this.userId = userId;
		}

		public String getUsername() {
			return username;
		}

		public void setUsername(String username) {
			this.username = username;
		}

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

	public Integer getIncomeId() {
		return incomeId;
	}

	public void setIncomeId(Integer incomeId) {
		this.incomeId = incomeId;
	}

	public Integer getUserId() {
		return userId;
	}

	public void setUserId(Integer userId) {
		this.userId = userId;
	}

	public String getCurrency() {
		return currency;
	}

	public void setCurrency(String currency) {
		this.currency = currency;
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

	public String getCategoryName() {
		return categoryName;
	}

	public void setCategoryName(String categoryName) {
		this.categoryName = categoryName;
	}

	public String getDescription() {
		return description;
	}

	public void setDescription(String description) {
		this.description = description;
	}

	public PaymentMethod getPaymentMethod() {
		return paymentMethod;
	}

	public void setPaymentMethod(PaymentMethod paymentMethod) {
		this.paymentMethod = paymentMethod;
	}

	public IncomeResponseDTO() {
		super();
	}

}
