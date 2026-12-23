package com.example.integration;

import com.example.dataTransferObjects.ExpenseRequestDTO;
import com.example.dataTransferObjects.IncomeRequestDTO;
import com.example.dataTransferObjects.TransactionImportRowDTO;
import com.example.events.PrimaryCurrencyChangedEvent;
import com.example.events.PrimaryCurrencyChangedListener;
import com.example.service.ExpenseService;
import com.example.service.ImportService;
import com.example.service.IncomeService;
import com.example.service.SettingsService;
import com.fasterxml.jackson.databind.JsonNode;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

// Each race keeps one transaction open until the other one has run into its locks, so the order never varies.
class CurrencyRecalculationIT extends AbstractApiIntegrationTest {

    enum Kind {
        INCOME("incomes", "income_id", "description"),
        EXPENSE("expenses", "id", "expense_description");

        final String table;
        final String id;
        final String description;

        Kind(String table, String id, String description) {
            this.table = table;
            this.id = id;
            this.description = description;
        }
    }

    @Autowired private IncomeService incomeService;
    @Autowired private ExpenseService expenseService;
    @Autowired private ImportService importService;
    @Autowired private SettingsService settingsService;
    @Autowired private PrimaryCurrencyChangedListener listener;
    @Autowired private TransactionTemplate transactions;
    @Autowired private EntityManager entityManager;

    private ApiUser user;

    @BeforeEach
    void setUp() {
        user = newUser();
        stubFrankfurter("USD", "EUR", TX_DATE, 0.5);
    }

    private int create(Kind kind) {
        return kind == Kind.INCOME ? createIncome(user, 100, "original") : createExpense(user, 100, "original");
    }

    private Map<String, Object> body(Kind kind, double amount) {
        return kind == Kind.INCOME
                ? incomeBody(amount, "USD", TX_DATE, "edited")
                : expenseBody(amount, "USD", TX_DATE, "edited");
    }

    private void save(Kind kind, double amount) {
        if (kind == Kind.INCOME) {
            incomeService.saveIncome(objectMapper.convertValue(body(kind, amount), IncomeRequestDTO.class), user.username());
        } else {
            expenseService.saveExpense(objectMapper.convertValue(body(kind, amount), ExpenseRequestDTO.class), user.username());
        }
    }

    private void edit(Kind kind, int id, double amount) {
        if (kind == Kind.INCOME) {
            incomeService.updateIncome(id, objectMapper.convertValue(body(kind, amount), IncomeRequestDTO.class), user.username());
        } else {
            expenseService.updateExpense(id, objectMapper.convertValue(body(kind, amount), ExpenseRequestDTO.class), user.username());
        }
    }

    private ResponseEntity<String> editOverHttp(Kind kind, int id, double amount) {
        return call(HttpMethod.PUT, "/api/" + kind.table + "/" + id, user, body(kind, amount));
    }

    private ResponseEntity<String> changeCurrencyOverHttp() {
        return call(HttpMethod.PUT, "/api/settings/currency", user, Map.of("primaryCurrency", "EUR"));
    }

    private void runBackgroundPass() {
        listener.onPrimaryCurrencyChanged(new PrimaryCurrencyChangedEvent(user.id(), user.username(), "EUR"));
    }

    private <T> T raceAgainst(Runnable stillSaving, Supplier<T> other) throws Exception {
        CompletableFuture<T> result = transactions.execute(status -> {
            stillSaving.run();
            entityManager.flush();
            CompletableFuture<T> started = CompletableFuture.supplyAsync(other);
            await().atMost(Duration.ofSeconds(10)).until(() -> started.isDone() || someoneWaitsForALock());
            return started;
        });
        return result.get(20, TimeUnit.SECONDS);
    }

    private boolean someoneWaitsForALock() {
        return jdbc.queryForObject("SELECT count(*) FROM pg_locks WHERE NOT granted", Integer.class) > 0;
    }

    private void assertStored(Kind kind, double amount, String description, double converted) {
        assertThat(jdbc.queryForList("SELECT amount, " + kind.description + " AS description, amount_primary_currency AS converted FROM "
                + kind.table + " WHERE user_id = ?", user.id())).singleElement().satisfies(row -> {
            assertThat((BigDecimal) row.get("amount")).isEqualByComparingTo(BigDecimal.valueOf(amount));
            assertThat(row.get("description")).isEqualTo(description);
            assertThat((BigDecimal) row.get("converted")).isEqualByComparingTo(BigDecimal.valueOf(converted));
        });
    }

    // With the same amount the row is still the one that was converted, and only the description must survive.
    @ParameterizedTest
    @CsvSource({"INCOME, 300, 150", "INCOME, 100, 50", "EXPENSE, 300, 150", "EXPENSE, 100, 50"})
    void backgroundPass_transactionEditedMeanwhile_keepsTheEdit(Kind kind, double amount, double converted) throws Exception {
        int id = create(kind);
        jdbc.update("UPDATE users SET primary_currency = 'EUR' WHERE user_id = ?", user.id());

        raceAgainst(() -> edit(kind, id, amount), () -> {
            runBackgroundPass();
            return null;
        });

        assertStored(kind, amount, "edited", converted);
    }

    @ParameterizedTest
    @EnumSource(Kind.class)
    void currencyChange_editStillSavingWithTheOldCurrency_convertsTheEdit(Kind kind) throws Exception {
        int id = create(kind);

        ResponseEntity<String> response = raceAgainst(() -> edit(kind, id, 300), this::changeCurrencyOverHttp);

        assertThat(response.getStatusCode().value()).isEqualTo(200);
        assertStored(kind, 300, "edited", 150);
    }

    @ParameterizedTest
    @EnumSource(Kind.class)
    void edit_currencyChangeStillSaving_usesTheNewCurrency(Kind kind) throws Exception {
        int id = create(kind);

        ResponseEntity<String> response = raceAgainst(
                () -> settingsService.updatePrimaryCurrency(user.username(), "EUR"), () -> editOverHttp(kind, id, 300));

        assertStored(kind, 300, "edited", 150);
        JsonNode body = json(response);
        assertThat(body.get("primaryCurrency").asText()).isEqualTo("EUR");
        assertThat(body.get("amountPrimaryCurrency").asDouble()).isEqualTo(150.0);
    }

    @ParameterizedTest
    @EnumSource(Kind.class)
    void currencyChange_newTransactionStillSaving_convertsIt(Kind kind) throws Exception {
        raceAgainst(() -> save(kind, 300), this::changeCurrencyOverHttp);

        assertStored(kind, 300, "edited", 150);
    }

    @Test
    void currencyChange_importStillSaving_convertsTheImportedRows() throws Exception {
        TransactionImportRowDTO row = objectMapper.convertValue(Map.of("kind", "income", "amount", 300, "currency", "USD",
                "date", TX_DATE, "categoryName", "Salary", "description", "edited", "paymentMethod", "CASH"),
                TransactionImportRowDTO.class);

        raceAgainst(() -> importService.importTransactions(List.of(row), user.username()), this::changeCurrencyOverHttp);

        assertStored(Kind.INCOME, 300, "edited", 150);
    }

    // The pass may wait for the FX provider, and the user must be able to keep working in the meantime.
    @ParameterizedTest
    @EnumSource(Kind.class)
    void backgroundPass_stillRunning_doesNotHoldUpAnEdit(Kind kind) {
        int id = create(kind);
        changeCurrencyOverHttp();

        transactions.executeWithoutResult(status -> {
            runBackgroundPass();
            entityManager.flush();
            assertThat(CompletableFuture.supplyAsync(() -> editOverHttp(kind, id, 300).getStatusCode().value()))
                    .succeedsWithin(Duration.ofSeconds(10)).isEqualTo(200);
        });

        assertStored(kind, 300, "edited", 150);
    }

    @ParameterizedTest
    @EnumSource(Kind.class)
    void currencyChange_onlyTheConvertedAmountChanges_keepsUpdatedAt(Kind kind) {
        int id = create(kind);
        String updatedAt = "SELECT updated_at::text FROM " + kind.table + " WHERE " + kind.id + " = ?";
        String before = jdbc.queryForObject(updatedAt, String.class, id);

        changeCurrencyOverHttp();

        assertStored(kind, 100, "original", 50);
        assertThat(jdbc.queryForObject(updatedAt, String.class, id)).isEqualTo(before);
    }
}
