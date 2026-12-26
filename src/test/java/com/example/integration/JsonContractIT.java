package com.example.integration;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.ResponseEntity;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

// The bodies are compared as text, because parsing them would hide a change in field order or number format.
class JsonContractIT extends AbstractApiIntegrationTest {

    private static final String ISO_LOCAL = "\\d{4}-\\d{2}-\\d{2}T\\d{2}:\\d{2}:\\d{2}(\\.\\d{1,9})?";

    private String income(ApiUser user, int id) {
        return "{\"incomeId\":" + id + ",\"amount\":1234.5,\"currency\":\"USD\",\"date\":\"2026-07-01\",\"categoryId\":"
                + globalCategoryId("Salary") + ",\"categoryName\":\"Salary\",\"userId\":" + user.id()
                + ",\"description\":\"pay\",\"amountPrimaryCurrency\":1234.5,\"primaryCurrency\":\"USD\",\"paymentMethod\":\"CASH\"}";
    }

    private String expense(ApiUser user, int id) {
        return "{\"id\":" + id + ",\"amount\":1000.0,\"currency\":\"USD\",\"date\":\"2026-07-01\",\"categoryId\":"
                + globalCategoryId("Food") + ",\"categoryName\":\"Food\",\"description\":\"food\",\"paymentMethod\":\"CASH\",\"userId\":"
                + user.id() + ",\"amountPrimaryCurrency\":1000.0,\"primaryCurrency\":\"USD\"}";
    }

    private static String pageOf(String row) {
        return "{\"content\":[" + row + "],\"pageNo\":0,\"pageSize\":1000,\"totalElements\":1,\"totalPages\":1,\"last\":true}";
    }

    @Test
    void income_createReadAndList_matchTheAgreedContract() {
        ApiUser user = newUser();

        ResponseEntity<String> created = call(HttpMethod.POST, "/api/incomes", user, incomeBody(1234.5, "USD", TX_DATE, "pay"));

        int id = json(created).get("incomeId").asInt();
        assertThat(created.getBody()).isEqualTo(income(user, id));
        assertThat(call(HttpMethod.GET, "/api/incomes/" + id, user, null).getBody()).isEqualTo(income(user, id));
        assertThat(call(HttpMethod.GET, "/api/incomes", user, null).getBody()).isEqualTo(pageOf(income(user, id)));
    }

    @Test
    void expense_createAndList_matchTheAgreedContract() {
        ApiUser user = newUser();

        ResponseEntity<String> created = call(HttpMethod.POST, "/api/expenses", user, expenseBody(1000, "USD", TX_DATE, "food"));

        int id = json(created).get("id").asInt();
        assertThat(created.getBody()).isEqualTo(expense(user, id));
        assertThat(call(HttpMethod.GET, "/api/expenses", user, null).getBody()).isEqualTo(pageOf(expense(user, id)));
    }

    @Test
    void register_userProfile_matchesTheAgreedContract() {
        ResponseEntity<String> response = call(HttpMethod.POST, "/api/users/register", null,
                Map.of("username", "contract", "email", "contract@test.com", "password", PASSWORD));

        assertThat(response.getBody()).matches("\\{\"userId\":\\d+,\"username\":\"contract\",\"email\":\"contract@test\\.com\","
                + "\"creationDate\":\"\\d{4}-\\d{2}-\\d{2}T\\d{2}:\\d{2}:\\d{2}\\.\\d{3}\\+00:00\"}");
    }

    @Test
    void error_matchesTheAgreedContract() {
        assertThat(call(HttpMethod.GET, "/api/incomes/999999", newUser(), null).getBody())
                .matches("\\{\"httpCode\":404,\"message\":\"[^\"]+\",\"timeStamp\":\"" + ISO_LOCAL + "\"}");
    }

    @Test
    void createIncome_unknownFieldAndTextAfterTheBody_areIgnored() {
        String body = "{\"amount\":10,\"currency\":\"USD\",\"date\":\"" + TX_DATE + "\",\"categoryId\":" + globalCategoryId("Salary")
                + ",\"paymentMethod\":\"CASH\",\"unknown\":true} trailing";

        assertThat(call(HttpMethod.POST, "/api/incomes", newUser(), body).getStatusCode().value()).isEqualTo(201);
    }
}
