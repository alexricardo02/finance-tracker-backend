package com.example.repository;

import com.example.models.Category;
import com.example.models.PaymentMethod;
import com.example.models.TransactionType;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

@Repository
public class SummaryRepository {

    public enum Section { TOTAL, CATEGORY, PAYMENT_METHOD, MONTH, DAY }

    // label is the category, payment method, month or day of the row, and null for TOTAL.
    public record Row(Section section, TransactionType type, String label, BigDecimal total) {}

    // One statement for all sections, so a transaction saved meanwhile cannot make the totals and the
    // breakdowns disagree. Labels are resolved before grouping so that missing values merge with real rows
    // of the same name.
    private static final String TRANSACTIONS = """
            SELECT CASE WHEN GROUPING(category) = 0 THEN 'CATEGORY'
                        WHEN GROUPING(payment_method) = 0 THEN 'PAYMENT_METHOD'
                        WHEN GROUPING(month) = 0 THEN 'MONTH'
                        WHEN GROUPING(day) = 0 THEN 'DAY'
                        ELSE 'TOTAL' END AS section,
                   type,
                   COALESCE(category, payment_method, month, day) AS label,
                   SUM(amount) AS total
            FROM (
                SELECT t.type,
                       COALESCE(c.name, :missingCategory) AS category,
                       COALESCE(t.payment_method, :missingPaymentMethod) AS payment_method,
                       to_char(t.date, 'YYYY-MM') AS month,
                       to_char(t.date, 'YYYY-MM-DD') AS day,
                       t.amount
                FROM (
                    SELECT 'INCOME' AS type, user_id, category_id, payment_method, date,
                           COALESCE(amount_primary_currency, amount) AS amount
                    FROM incomes WHERE deleted_at IS NULL
                    UNION ALL
                    SELECT 'EXPENSE', user_id, category_id, payment_method, date,
                           COALESCE(amount_primary_currency, amount)
                    FROM expenses WHERE deleted_at IS NULL
                ) t
                LEFT JOIN categories c ON c.category_id = t.category_id
                WHERE t.user_id = :userId""";

    private static final String GROUPS = """

            ) labelled
            GROUP BY GROUPING SETS ((type), (type, category), (type, payment_method), (type, month), (type, day))
            ORDER BY month, day, total DESC, label""";

    private final NamedParameterJdbcTemplate jdbc;

    public SummaryRepository(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public List<Row> summarize(int userId, LocalDate startDate, LocalDate endDate, Long categoryId,
                               PaymentMethod paymentMethod, TransactionType type) {
        MapSqlParameterSource params = new MapSqlParameterSource("userId", userId)
                .addValue("missingCategory", Category.MISSING_LABEL)
                .addValue("missingPaymentMethod", PaymentMethod.OTHER.name());

        // Only fixed fragments are appended; every value is bound.
        StringBuilder sql = new StringBuilder(TRANSACTIONS);
        if (startDate != null) {
            sql.append(" AND t.date >= :startDate");
            params.addValue("startDate", startDate);
        }
        if (endDate != null) {
            sql.append(" AND t.date <= :endDate");
            params.addValue("endDate", endDate);
        }
        if (categoryId != null) {
            sql.append(" AND t.category_id = :categoryId");
            params.addValue("categoryId", categoryId);
        }
        if (paymentMethod != null) {
            sql.append(" AND t.payment_method = :paymentMethod");
            params.addValue("paymentMethod", paymentMethod.name());
        }
        if (type != null) {
            sql.append(" AND t.type = :type");
            params.addValue("type", type.name());
        }
        sql.append(GROUPS);

        return jdbc.query(sql.toString(), params, (rs, rowNum) -> new Row(
                Section.valueOf(rs.getString("section")),
                TransactionType.valueOf(rs.getString("type")),
                rs.getString("label"),
                rs.getBigDecimal("total")));
    }
}
