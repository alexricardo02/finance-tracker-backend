package com.example.integration;

import com.example.dataTransferObjects.ExpenseResponseDTO;
import com.example.dataTransferObjects.IncomeResponseDTO;
import com.example.service.ExpenseService;
import com.example.service.IncomeService;
import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.function.IntFunction;

import static org.assertj.core.api.Assertions.assertThat;

// Without a unique sort key PostgreSQL may order rows with the same date differently for every page.
class StablePaginationIT extends AbstractApiIntegrationTest {

    private static final int ROWS = 23;
    private static final int PAGE_SIZE = 5;
    private static final int PAGES = 5;

    @Autowired private IncomeService incomeService;
    @Autowired private ExpenseService expenseService;

    @ParameterizedTest
    @ValueSource(strings = {"", "&startDate=" + TX_DATE + "&endDate=" + TX_DATE + "&paymentMethod=CASH"})
    void getIncomes_sameDate_everyRowAppearsOnceAcrossPages(String filters) {
        ApiUser user = newUser();
        List<Integer> created = create(i -> createIncome(user, 1, "i" + i));
        scatterRows("incomes", "income_id", user);

        assertEveryRowOnceNewestFirst(created, page -> ids("/api/incomes", page, filters, "incomeId", user));
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "&startDate=" + TX_DATE + "&endDate=" + TX_DATE + "&paymentMethod=CASH"})
    void getExpenses_sameDate_everyRowAppearsOnceAcrossPages(String filters) {
        ApiUser user = newUser();
        List<Integer> created = create(i -> createExpense(user, 1, "e" + i));
        scatterRows("expenses", "id", user);

        assertEveryRowOnceNewestFirst(created, page -> ids("/api/expenses", page, filters, "id", user));
    }

    // No endpoint calls these two at the moment.
    @Test
    void currentUserPages_sameDate_everyRowAppearsOnceAcrossPages() {
        ApiUser user = newUser();
        List<Integer> incomes = create(i -> createIncome(user, 1, "i" + i));
        scatterRows("incomes", "income_id", user);
        List<Integer> expenses = create(i -> createExpense(user, 1, "e" + i));
        scatterRows("expenses", "id", user);

        assertEveryRowOnceNewestFirst(incomes, page -> incomeService
                .getIncomesForCurrentUserPaginated(user.username(), page, PAGE_SIZE).getContent().stream()
                .map(IncomeResponseDTO::getIncomeId).toList());
        assertEveryRowOnceNewestFirst(expenses, page -> expenseService
                .getExpensesForCurrentUserPaginated(user.username(), page, PAGE_SIZE).getContent().stream()
                .map(ExpenseResponseDTO::getId).toList());
    }

    private static List<Integer> create(IntFunction<Integer> creator) {
        List<Integer> ids = new ArrayList<>();
        for (int i = 0; i < ROWS; i++) {
            ids.add(creator.apply(i));
        }
        return ids;
    }

    // The filtered pages come from an index scan, which returns rows with the same date in physical order. That
    // is also the order of the ids until rows move. Only changing an indexed column gives a row a new index entry.
    private void scatterRows(String table, String idColumn, ApiUser user) {
        for (String step : List.of("+ 1", "- 1")) {
            jdbc.update("UPDATE " + table + " SET date = date " + step + " WHERE user_id = ? AND " + idColumn + " % 3 = 0",
                    user.id());
        }
    }

    private List<Integer> ids(String path, int page, String filters, String idField, ApiUser user) {
        JsonNode body = json(call(HttpMethod.GET, path + "?page=" + page + "&size=" + PAGE_SIZE + filters, user, null));
        List<Integer> ids = new ArrayList<>();
        body.get("content").forEach(row -> ids.add(row.get(idField).asInt()));
        return ids;
    }

    private static void assertEveryRowOnceNewestFirst(List<Integer> created, IntFunction<List<Integer>> readPage) {
        List<Integer> read = new ArrayList<>();
        for (int page = 0; page < PAGES; page++) {
            read.addAll(readPage.apply(page));
        }
        assertThat(read).containsExactlyInAnyOrderElementsOf(created);
        assertThat(read).isSortedAccordingTo(Comparator.reverseOrder());
    }
}
