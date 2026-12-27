package com.example.integration;

import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.ResponseEntity;

import javax.sql.DataSource;
import java.io.ByteArrayInputStream;
import java.sql.Connection;
import java.sql.Statement;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

class ExportIT extends AbstractApiIntegrationTest {

    @Autowired private DataSource dataSource;

    private ResponseEntity<byte[]> export(ApiUser user, String format) {
        HttpHeaders headers = new HttpHeaders();
        headers.add(HttpHeaders.COOKIE, user.cookie());
        return rest.exchange("/api/exports/transactions?format=" + format, HttpMethod.GET,
                new HttpEntity<>(headers), byte[].class);
    }

    @Test
    void export_xlsx_returnsAWorkbookWithTheTransactions() throws Exception {
        ApiUser user = newUser();
        createIncome(user, 1200.5, "July paycheck");
        createExpense(user, 45.25, "Groceries");

        ResponseEntity<byte[]> response = export(user, "xlsx");

        assertThat(response.getStatusCode().value()).isEqualTo(200);
        try (XSSFWorkbook workbook = new XSSFWorkbook(new ByteArrayInputStream(response.getBody()))) {
            Sheet sheet = workbook.getSheet("Transactions");
            assertThat(sheet.getLastRowNum()).isEqualTo(2);
            assertThat(sheet.getRow(1).getCell(3).getStringCellValue()).isEqualTo("July paycheck");
            assertThat(sheet.getRow(1).getCell(5).getNumericCellValue()).isEqualTo(1200.5);
            assertThat(sheet.getRow(2).getCell(3).getStringCellValue()).isEqualTo("Groceries");
        }
    }

    @Test
    void export_anotherUsersExportIsRunning_returns503AndOnlyExportsAreAffected() throws Exception {
        ApiUser alice = newUser();
        ApiUser bob = newUser();
        CompletableFuture<ResponseEntity<byte[]>> running;

        // The lock keeps the first export waiting inside its query for as long as the test needs.
        try (Connection connection = dataSource.getConnection(); Statement statement = connection.createStatement()) {
            connection.setAutoCommit(false);
            statement.execute("LOCK TABLE expenses IN ACCESS EXCLUSIVE MODE");
            running = CompletableFuture.supplyAsync(() -> export(alice, "xlsx"));
            await().until(() -> jdbc.queryForObject(
                    "SELECT count(*) FROM pg_locks WHERE NOT granted AND relation = 'expenses'::regclass", Integer.class) == 1);

            // Without the limit this export would wait for the lock too, and the test would never end.
            ResponseEntity<String> refused = CompletableFuture.supplyAsync(
                    () -> call(HttpMethod.GET, "/api/exports/transactions?format=csv", bob, null)).get(10, TimeUnit.SECONDS);

            assertErrorShape(refused, 503);
            assertThat(json(refused).get("message").asText()).isEqualTo("Service temporarily unavailable");
            assertThat(refused.getHeaders().getFirst(HttpHeaders.RETRY_AFTER)).isEqualTo("30");
            assertThat(refused.getHeaders().getFirst(HttpHeaders.CONTENT_DISPOSITION)).isNull();
            assertThat(call(HttpMethod.GET, "/api/categories", bob, null).getStatusCode().value()).isEqualTo(200);
            connection.rollback();
        }

        assertThat(running.get(10, TimeUnit.SECONDS).getStatusCode().value()).isEqualTo(200);
        assertThat(export(bob, "csv").getStatusCode().value()).isEqualTo(200);
    }
}
