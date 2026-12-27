package com.example.integration;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.ResponseEntity;

import java.math.BigDecimal;
import java.util.HashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class MoneyPrecisionIT extends AbstractApiIntegrationTest {

    @Test
    void amounts_thatDoublesCannotAdd_haveAnExactTotal() {
        ApiUser user = newUser();
        createIncome(user, 0.1, "a");
        createIncome(user, 0.2, "b");

        assertThat(call(HttpMethod.GET, "/api/incomes/total-month?month=JULY", user, null).getBody()).isEqualTo("0.3");
    }

    @Test
    void responses_returnAmountsAsJsonNumbersWithoutPadding() {
        ApiUser user = newUser();
        createIncome(user, 100, "a");
        createExpense(user, 12.34, "b");

        assertThat(call(HttpMethod.GET, "/api/incomes", user, null).getBody())
                .contains("\"amount\":100.0,", "\"amountPrimaryCurrency\":100.0,");
        assertThat(call(HttpMethod.GET, "/api/expenses", user, null).getBody())
                .contains("\"amount\":12.34,", "\"amountPrimaryCurrency\":12.34,");
    }

    @Test
    void csvExport_showsStoredAmountsWithoutPadding() {
        ApiUser user = newUser();
        createIncome(user, 100, "a");
        createExpense(user, 12.3456, "b");

        String csv = call(HttpMethod.GET, "/api/exports/transactions?format=csv", user, null).getBody();

        assertThat(csv).contains(",100.0,USD,100.0,USD", ",12.3456,USD,12.3456,USD").doesNotContain("100.0000");
    }

    @Test
    void createAndImport_moreThanFourDecimals_return400() {
        ApiUser user = newUser();
        Map<String, Object> income = new HashMap<>(incomeBody(1, "USD", TX_DATE, "a"));
        income.put("amount", new BigDecimal("1.00001"));
        Map<String, Object> expense = new HashMap<>(expenseBody(1, "USD", TX_DATE, "a"));
        expense.put("amount", new BigDecimal("1.00001"));
        String rows = "[{\"kind\":\"income\",\"amount\":1.00001,\"currency\":\"USD\",\"date\":\"" + TX_DATE
                + "\",\"categoryName\":\"Salary\"}]";

        assertTooPrecise(call(HttpMethod.POST, "/api/incomes", user, income));
        assertTooPrecise(call(HttpMethod.POST, "/api/expenses", user, expense));
        assertTooPrecise(call(HttpMethod.POST, "/api/imports/transactions", user, rows));
    }

    private void assertTooPrecise(ResponseEntity<String> response) {
        assertErrorShape(response, 400);
        assertThat(json(response).get("message").asString()).isEqualTo("Amount must have at most 4 decimal places");
    }
}
