package com.example.integration;

import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.FlywayException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class MoneyMigrationIT extends AbstractIntegrationTest {

    private DriverManagerDataSource database;
    private JdbcTemplate jdbc;

    // A separate database, because the shared one has already passed V4.
    @BeforeEach
    void migrateFreshDatabaseToV3() {
        String name = "money_" + UUID.randomUUID().toString().replace("-", "");
        new JdbcTemplate(dataSource(POSTGRES.getJdbcUrl())).execute("CREATE DATABASE " + name);
        database = dataSource(POSTGRES.getJdbcUrl().replace("/" + POSTGRES.getDatabaseName(), "/" + name));
        jdbc = new JdbcTemplate(database);
        migrateTo("3");
        jdbc.update("INSERT INTO users (user_id, creation_date, email, password_hash, username) "
                + "VALUES (1, now(), 'a@test.com', 'hash', 'a')");
    }

    private DriverManagerDataSource dataSource(String jdbcUrl) {
        return new DriverManagerDataSource(jdbcUrl, POSTGRES.getUsername(), POSTGRES.getPassword());
    }

    private void migrateTo(String version) {
        Flyway.configure().dataSource(database).table("flyway_ci_history").target(version).load().migrate();
    }

    private void insert(String table, String amount, String primary, boolean deleted) {
        jdbc.update("INSERT INTO " + table + " (amount, amount_primary_currency, currency, date, user_id, deleted_at) "
                + "VALUES (?::float8, ?::float8, 'USD', '2026-07-01', 1, CASE WHEN ? THEN now() END)", amount, primary, deleted);
    }

    private List<BigDecimal> values(String table, String column) {
        String id = table.equals("incomes") ? "income_id" : "id";
        return jdbc.queryForList("SELECT " + column + " FROM " + table + " ORDER BY " + id, BigDecimal.class);
    }

    private List<String> amountColumnTypes() {
        return jdbc.queryForList("SELECT DISTINCT format_type(atttypid, atttypmod) FROM pg_attribute "
                + "WHERE attrelid IN ('incomes'::regclass, 'expenses'::regclass) "
                + "AND attname IN ('amount', 'amount_primary_currency')", String.class);
    }

    @ParameterizedTest
    @CsvSource({"incomes", "expenses"})
    void v4_keepsStoredDecimalsAndMakesSumsExact(String table) {
        insert(table, "0.1", "0.1", false);
        insert(table, "0.2", "0.2", false);
        assertThat(jdbc.queryForObject("SELECT sum(amount)::text FROM " + table, String.class)).isEqualTo("0.30000000000000004");

        migrateTo("4");

        assertThat(amountColumnTypes()).containsExactly("numeric(24,4)");
        assertThat(values(table, "amount")).usingElementComparator(BigDecimal::compareTo)
                .containsExactly(new BigDecimal("0.1"), new BigDecimal("0.2"));
        for (String column : List.of("amount", "amount_primary_currency")) {
            assertThat(jdbc.queryForObject("SELECT sum(" + column + ") FROM " + table, BigDecimal.class))
                    .isEqualByComparingTo("0.3");
        }
    }

    // A direct float8 -> numeric cast keeps 15 significant digits and would store 123456789012.3460.
    @Test
    void v4_roundsToFourDecimalsWithoutLosingLargeAmounts() {
        insert("incomes", "123456789012.3456", "0.30000000000000004", false);
        insert("incomes", "10.123456789", "1.00005", true);
        insert("incomes", "1000000000000", null, false);

        migrateTo("4");

        assertThat(values("incomes", "amount")).usingElementComparator(BigDecimal::compareTo).containsExactly(
                new BigDecimal("123456789012.3456"), new BigDecimal("10.1235"), new BigDecimal("1000000000000"));
        assertThat(values("incomes", "amount_primary_currency").subList(0, 2)).usingElementComparator(BigDecimal::compareTo)
                .containsExactly(new BigDecimal("0.3"), new BigDecimal("1.0001"));
        assertThat(values("incomes", "amount_primary_currency").get(2)).isNull();
    }

    @ParameterizedTest
    @CsvSource({
            "incomes,amount,NaN", "incomes,amount_primary_currency,Infinity",
            "expenses,amount,-Infinity", "expenses,amount_primary_currency,NaN"})
    void v4_nonFiniteValue_stopsBeforeAnyChangeAndNamesTheColumn(String table, String column, String value) {
        boolean inAmount = column.equals("amount");
        insert("incomes", "10.123456789", "1", false);
        insert(table, inAmount ? value : "1", inAmount ? "1" : value, false);
        insert(table, inAmount ? value : "1", inAmount ? "1" : value, true);

        assertThatThrownBy(() -> migrateTo("4"))
                .isInstanceOf(FlywayException.class)
                .hasMessageContaining(table + "." + column + ": 2 row(s)");

        assertThat(amountColumnTypes()).containsExactly("double precision");
        assertThat(jdbc.queryForObject("SELECT amount FROM incomes ORDER BY income_id LIMIT 1", Double.class)).isEqualTo(10.123456789);
    }

    @Test
    void v4_nonFiniteValuesInSeveralColumns_reportsAllOfThem() {
        insert("incomes", "NaN", "Infinity", false);
        insert("expenses", "1", "-Infinity", true);

        assertThatThrownBy(() -> migrateTo("4"))
                .hasMessageContaining("incomes.amount: 1 row(s), incomes.amount_primary_currency: 1 row(s), "
                        + "expenses.amount_primary_currency: 1 row(s)");
    }
}
