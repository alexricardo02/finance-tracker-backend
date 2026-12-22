package com.example.integration;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.HttpMethod;
import org.springframework.http.ResponseEntity;

import java.util.List;
import java.util.stream.StreamSupport;

import static org.assertj.core.api.Assertions.assertThat;

class SummaryIT extends AbstractApiIntegrationTest {

    private ApiUser user;
    private int salary;
    private int food;

    @BeforeEach
    void seedUser() {
        user = newUser();
        salary = globalCategoryId("Salary");
        food = globalCategoryId("Food");
    }

    // Written with SQL because the API allows 60 mutations per minute and never stores null categories,
    // null payment methods or a missing converted amount.
    private void insert(String table, ApiUser owner, String amount, String primary, String date, Integer category, String method) {
        jdbc.update("INSERT INTO " + table + " (amount, amount_primary_currency, currency, date, user_id, category_id, payment_method) "
                + "VALUES (?::numeric, ?::numeric, 'USD', ?::date, ?, ?, ?)", amount, primary, date, owner.id(), category, method);
    }

    private void income(String amount, String date) {
        insert("incomes", user, amount, amount, date, salary, "BANK_TRANSFER");
    }

    private void expense(String amount, String date, Integer category, String method) {
        insert("expenses", user, amount, amount, date, category, method);
    }

    private ResponseEntity<String> get(ApiUser caller, String query) {
        return call(HttpMethod.GET, "/api/summary" + query, caller, null);
    }

    private JsonNode summary(String query) {
        ResponseEntity<String> response = get(user, query);
        assertThat(response.getStatusCode().value()).as(response.getBody()).isEqualTo(200);
        return json(response);
    }

    private static void assertTotals(JsonNode summary, String income, String expense, String balance) {
        assertThat(summary.get("totalIncome").decimalValue()).as("totalIncome").isEqualByComparingTo(income);
        assertThat(summary.get("totalExpense").decimalValue()).as("totalExpense").isEqualByComparingTo(expense);
        assertThat(summary.get("balance").decimalValue()).as("balance").isEqualByComparingTo(balance);
    }

    private static List<String> rows(JsonNode summary, String array) {
        return StreamSupport.stream(summary.get(array).spliterator(), false).map(JsonNode::toString).toList();
    }

    @Test
    void summary_matchesTheAgreedContract() {
        jdbc.update("UPDATE users SET primary_currency = 'EUR' WHERE user_id = ?", user.id());
        income("1234.5", "2026-11-30");
        expense("975", "2026-12-01", food, "CREDIT_CARD");
        expense("25", "2026-12-22", food, "CREDIT_CARD");

        assertThat(get(user, "").getBody()).isEqualTo("{\"primaryCurrency\":\"EUR\","
                + "\"totalIncome\":1234.5,\"totalExpense\":1000.0,\"balance\":234.5,"
                + "\"incomeByCategory\":[{\"category\":\"Salary\",\"total\":1234.5}],"
                + "\"expenseByCategory\":[{\"category\":\"Food\",\"total\":1000.0}],"
                + "\"expenseByPaymentMethod\":[{\"paymentMethod\":\"CREDIT_CARD\",\"total\":1000.0}],"
                + "\"monthly\":[{\"month\":\"2026-11\",\"income\":1234.5,\"expense\":0.0},"
                + "{\"month\":\"2026-12\",\"income\":0.0,\"expense\":1000.0}],"
                + "\"daily\":[{\"date\":\"2026-11-30\",\"income\":1234.5,\"expense\":0.0},"
                + "{\"date\":\"2026-12-01\",\"income\":0.0,\"expense\":975.0},"
                + "{\"date\":\"2026-12-22\",\"income\":0.0,\"expense\":25.0}]}");
    }

    @Test
    void summary_moreThanAThousandTransactionsOfEachKind_countsThemAllExactly() {
        for (String table : List.of("incomes", "expenses")) {
            jdbc.update("INSERT INTO " + table + " (amount, amount_primary_currency, currency, date, user_id, category_id, payment_method) "
                            + "SELECT 0.1, 0.1, 'USD', DATE '2026-01-01' + (n % 300), ?, ?, 'CASH' FROM generate_series(1, ?) n",
                    user.id(), food, table.equals("incomes") ? 1503 : 1201);
        }

        JsonNode summary = summary("");

        assertTotals(summary, "150.3", "120.1", "30.2");
        assertThat(summary.get("daily")).hasSize(300);
        assertThat(summary.get("monthly")).hasSize(10);
        assertThat(rows(summary, "expenseByCategory")).containsExactly("{\"category\":\"Food\",\"total\":120.1}");
    }

    @Test
    void summary_newUser_returnsZerosAndEmptyArrays() {
        assertThat(get(user, "").getBody()).isEqualTo("{\"primaryCurrency\":\"USD\","
                + "\"totalIncome\":0.0,\"totalExpense\":0.0,\"balance\":0.0,"
                + "\"incomeByCategory\":[],\"expenseByCategory\":[],\"expenseByPaymentMethod\":[],"
                + "\"monthly\":[],\"daily\":[]}");
    }

    @Test
    void summary_usesConvertedAmountAndFallsBackToTheOriginal() {
        insert("incomes", user, "100", "50", "2026-07-01", salary, "CASH");
        insert("incomes", user, "30", null, "2026-07-01", salary, "CASH");

        assertTotals(summary(""), "80", "0", "80");
    }

    @Test
    void summary_startAndEndDate_areInclusive() {
        income("1", "2026-06-30");
        income("10", "2026-07-01");
        income("100", "2026-07-31");
        income("1000", "2026-08-01");

        assertTotals(summary("?startDate=2026-07-01&endDate=2026-07-31"), "110", "0", "110");
        assertTotals(summary("?startDate=2026-07-31"), "1100", "0", "1100");
        assertTotals(summary("?endDate=2026-07-01"), "11", "0", "11");
    }

    @Test
    void summary_categoryAndPaymentMethodFilters_applyToEverySection() {
        income("500", "2026-07-01");
        expense("10", "2026-07-02", food, "CASH");
        expense("20", "2026-07-03", food, "CREDIT_CARD");
        expense("40", "2026-07-04", globalCategoryId("Rent"), "CASH");

        JsonNode byCategory = summary("?categoryId=" + food);
        assertTotals(byCategory, "0", "30", "-30");
        assertThat(byCategory.get("incomeByCategory")).isEmpty();
        assertThat(byCategory.get("daily")).hasSize(2);

        assertTotals(summary("?paymentMethod=CASH"), "0", "50", "-50");
        JsonNode both = summary("?categoryId=" + food + "&paymentMethod=CREDIT_CARD");
        assertTotals(both, "0", "20", "-20");
        assertThat(rows(both, "expenseByPaymentMethod")).containsExactly("{\"paymentMethod\":\"CREDIT_CARD\",\"total\":20.0}");
    }

    @Test
    void summary_typeFilter_leavesTheOtherKindAtZero() {
        income("500", "2026-07-01");
        expense("10", "2026-07-02", food, "CASH");

        JsonNode incomes = summary("?type=INCOME");
        assertTotals(incomes, "500", "0", "500");
        assertThat(incomes.get("expenseByCategory")).isEmpty();
        assertThat(incomes.get("expenseByPaymentMethod")).isEmpty();
        assertThat(rows(incomes, "daily")).containsExactly("{\"date\":\"2026-07-01\",\"income\":500.0,\"expense\":0.0}");

        JsonNode expenses = summary("?type=EXPENSE");
        assertTotals(expenses, "0", "10", "-10");
        assertThat(expenses.get("incomeByCategory")).isEmpty();
        assertThat(rows(expenses, "monthly")).containsExactly("{\"month\":\"2026-07\",\"income\":0.0,\"expense\":10.0}");
    }

    @Test
    void summary_softDeletedTransactions_areExcluded() {
        int kept = createExpense(user, 10, "kept");
        int deleted = createExpense(user, 500, "deleted");
        int deletedIncome = createIncome(user, 900, "deleted");
        call(HttpMethod.DELETE, "/api/expenses/" + deleted, user, null);
        call(HttpMethod.DELETE, "/api/incomes/" + deletedIncome, user, null);

        JsonNode summary = summary("");

        assertThat(kept).isNotEqualTo(deleted);
        assertTotals(summary, "0", "10", "-10");
        assertThat(summary.get("incomeByCategory")).isEmpty();
    }

    @Test
    void summary_transactionsWithoutCategory_useTheLabelOfTheListEndpoints() {
        insert("incomes", user, "5", "5", "2026-07-01", null, "CASH");
        expense("3", "2026-07-01", null, "CASH");
        expense("10", "2026-07-01", food, "CASH");
        String label = json(call(HttpMethod.GET, "/api/incomes", user, null)).at("/content/0/categoryName").asText();

        JsonNode summary = summary("");

        assertThat(label).isEqualTo("Sin Categoría");
        assertTotals(summary, "5", "13", "-8");
        assertThat(rows(summary, "incomeByCategory")).containsExactly("{\"category\":\"" + label + "\",\"total\":5.0}");
        assertThat(rows(summary, "expenseByCategory")).containsExactly(
                "{\"category\":\"Food\",\"total\":10.0}", "{\"category\":\"" + label + "\",\"total\":3.0}");
    }

    @Test
    void summary_transactionsWithoutPaymentMethod_countAsOther() {
        expense("3", "2026-07-01", food, null);
        expense("4", "2026-07-01", food, "OTHER");
        expense("10", "2026-07-01", food, "CASH");

        JsonNode summary = summary("");

        assertTotals(summary, "0", "17", "-17");
        assertThat(rows(summary, "expenseByPaymentMethod")).containsExactly(
                "{\"paymentMethod\":\"CASH\",\"total\":10.0}", "{\"paymentMethod\":\"OTHER\",\"total\":7.0}");
    }

    // With both values missing, the row must still be labelled in its own sections and not read as the grand total.
    @Test
    void summary_onlyRowHasNoCategoryNorPaymentMethod_isNotMistakenForASubtotal() {
        expense("3", "2026-07-01", null, null);

        JsonNode summary = summary("");

        assertTotals(summary, "0", "3", "-3");
        assertThat(rows(summary, "expenseByCategory")).containsExactly("{\"category\":\"Sin Categoría\",\"total\":3.0}");
        assertThat(rows(summary, "expenseByPaymentMethod")).containsExactly("{\"paymentMethod\":\"OTHER\",\"total\":3.0}");
        assertThat(summary.get("monthly")).hasSize(1);
        assertThat(summary.get("daily")).hasSize(1);
    }

    @Test
    void summary_categoriesWithTheSameName_areMerged() {
        int ownFood = createCategory(user, "Food", "expense");
        expense("1", "2026-07-01", food, "CASH");
        expense("2", "2026-07-01", ownFood, "CASH");

        assertThat(rows(summary(""), "expenseByCategory")).containsExactly("{\"category\":\"Food\",\"total\":3.0}");
    }

    @Test
    void summary_twoUsers_neverSeeEachOthersTotals() {
        ApiUser bob = newUser();
        int aliceCategory = createCategory(user, "alice-secret", "expense");
        expense("10", "2026-07-01", aliceCategory, "CASH");
        insert("incomes", bob, "7", "7", "2026-07-01", salary, "CASH");

        assertTotals(summary(""), "0", "10", "-10");
        assertTotals(json(get(bob, "")), "7", "0", "7");
        assertTotals(json(get(bob, "?categoryId=" + aliceCategory)), "0", "0", "0");
        assertTotals(json(get(bob, "?userId=" + user.id() + "&username=" + user.username())), "7", "0", "7");
        assertThat(get(bob, "").getBody()).doesNotContain("alice-secret");
    }

    @Test
    void summary_newTransaction_isReflectedImmediately() {
        createIncome(user, 100, "a");
        assertTotals(summary(""), "100", "0", "100");

        createExpense(user, 30, "b");

        assertTotals(summary(""), "100", "30", "70");
    }

    @Test
    void summary_noToken_returns401() {
        assertThat(get(null, "").getStatusCode().value()).isEqualTo(401);
    }

    @ParameterizedTest
    @ValueSource(strings = {"type=income", "type=ALL", "paymentMethod=BITCOIN", "startDate=01/07/2026", "endDate=soon", "categoryId=x"})
    void summary_invalidParameter_returns400NamingIt(String query) {
        ResponseEntity<String> response = get(user, "?" + query);

        assertErrorShape(response, 400);
        assertThat(json(response).get("message").asText())
                .isEqualTo("Invalid value for parameter '" + query.substring(0, query.indexOf('=')) + "'");
    }
}
