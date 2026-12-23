package com.example.integration;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class RefreshTokenMigrationIT extends AbstractIntegrationTest {

    private static final String INSERT =
            "INSERT INTO refresh_tokens (token, user_id, expiry_date) VALUES (?, 1, now() + interval '7 days')";

    private DriverManagerDataSource dataSource(String jdbcUrl) {
        return new DriverManagerDataSource(jdbcUrl, POSTGRES.getUsername(), POSTGRES.getPassword());
    }

    // A separate database, because the shared one has already passed V5.
    private DriverManagerDataSource freshDatabase() {
        String name = "sessions_" + UUID.randomUUID().toString().replace("-", "");
        new JdbcTemplate(dataSource(POSTGRES.getJdbcUrl())).execute("CREATE DATABASE " + name);
        return dataSource(POSTGRES.getJdbcUrl().replace("/" + POSTGRES.getDatabaseName(), "/" + name));
    }

    private void migrateTo(DriverManagerDataSource dataSource, String version) {
        Flyway.configure().dataSource(dataSource).table("flyway_ci_history").target(version).load().migrate();
    }

    @Test
    void v5_keepsTheExistingSessionAndAllowsMoreForTheSameUser() {
        DriverManagerDataSource dataSource = freshDatabase();
        JdbcTemplate jdbc = new JdbcTemplate(dataSource);
        migrateTo(dataSource, "4");
        jdbc.update("INSERT INTO users (user_id, creation_date, email, password_hash, username) "
                + "VALUES (1, now(), 'a@test.com', 'hash', 'a')");
        jdbc.update(INSERT, "laptop");
        assertThatThrownBy(() -> jdbc.update(INSERT, "phone")).isInstanceOf(DuplicateKeyException.class);

        migrateTo(dataSource, "5");

        Map<String, Object> laptop = jdbc.queryForMap("SELECT * FROM refresh_tokens WHERE token = 'laptop'");
        assertThat(laptop).containsEntry("previous_token", null).containsEntry("rotated_at", null);
        jdbc.update(INSERT, "phone");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM refresh_tokens WHERE user_id = 1", Integer.class)).isEqualTo(2);
        assertThatThrownBy(() -> jdbc.update(INSERT, "phone")).isInstanceOf(DuplicateKeyException.class);
        assertThat(jdbc.queryForList("SELECT indexdef FROM pg_indexes WHERE tablename = 'refresh_tokens'", String.class))
                .anyMatch(index -> index.endsWith("(user_id)"))
                .anyMatch(index -> index.endsWith("(previous_token)"));
    }
}
