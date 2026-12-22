package com.example.service;

import com.example.dataTransferObjects.SummaryResponseDTO;
import com.example.dataTransferObjects.SummaryResponseDTO.CategoryTotal;
import com.example.dataTransferObjects.SummaryResponseDTO.DayTotal;
import com.example.dataTransferObjects.SummaryResponseDTO.MonthTotal;
import com.example.dataTransferObjects.SummaryResponseDTO.PaymentMethodTotal;
import com.example.exceptions.ResourceNotFoundException;
import com.example.models.PaymentMethod;
import com.example.models.TransactionType;
import com.example.models.User;
import com.example.repository.SummaryRepository;
import com.example.repository.SummaryRepository.Row;
import com.example.repository.SummaryRepository.Section;
import com.example.repository.UserRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static com.example.models.TransactionType.EXPENSE;
import static com.example.models.TransactionType.INCOME;

@Service
public class SummaryService {

    private final UserRepository userRepository;
    private final SummaryRepository summaryRepository;

    public SummaryService(UserRepository userRepository, SummaryRepository summaryRepository) {
        this.userRepository = userRepository;
        this.summaryRepository = summaryRepository;
    }

    @Transactional(readOnly = true)
    public SummaryResponseDTO getSummary(String username, LocalDate startDate, LocalDate endDate, Long categoryId,
                                         PaymentMethod paymentMethod, TransactionType type) {
        User user = userRepository.findByUsername(username)
                .orElseThrow(() -> new ResourceNotFoundException("User not found"));

        List<Row> rows = summaryRepository.summarize(
                user.getUserId(), startDate, endDate, categoryId, paymentMethod, type);

        BigDecimal income = total(rows, INCOME);
        BigDecimal expense = total(rows, EXPENSE);

        return new SummaryResponseDTO(user.getPrimaryCurrency(), income, expense, income.subtract(expense),
                byCategory(rows, INCOME),
                byCategory(rows, EXPENSE),
                rows.stream()
                        .filter(row -> row.section() == Section.PAYMENT_METHOD && row.type() == EXPENSE)
                        .map(row -> new PaymentMethodTotal(row.label(), row.total())).toList(),
                byPeriod(rows, Section.MONTH).entrySet().stream()
                        .map(e -> new MonthTotal(e.getKey(), amount(e.getValue(), INCOME), amount(e.getValue(), EXPENSE))).toList(),
                byPeriod(rows, Section.DAY).entrySet().stream()
                        .map(e -> new DayTotal(e.getKey(), amount(e.getValue(), INCOME), amount(e.getValue(), EXPENSE))).toList());
    }

    private static BigDecimal total(List<Row> rows, TransactionType type) {
        return rows.stream()
                .filter(row -> row.section() == Section.TOTAL && row.type() == type)
                .map(Row::total).findFirst().orElse(BigDecimal.ZERO);
    }

    private static List<CategoryTotal> byCategory(List<Row> rows, TransactionType type) {
        return rows.stream()
                .filter(row -> row.section() == Section.CATEGORY && row.type() == type)
                .map(row -> new CategoryTotal(row.label(), row.total())).toList();
    }

    // Keeps the ascending order of the query.
    private static Map<String, Map<TransactionType, BigDecimal>> byPeriod(List<Row> rows, Section section) {
        Map<String, Map<TransactionType, BigDecimal>> periods = new LinkedHashMap<>();
        for (Row row : rows) {
            if (row.section() == section) {
                periods.computeIfAbsent(row.label(), k -> new EnumMap<>(TransactionType.class)).put(row.type(), row.total());
            }
        }
        return periods;
    }

    private static BigDecimal amount(Map<TransactionType, BigDecimal> period, TransactionType type) {
        return period.getOrDefault(type, BigDecimal.ZERO);
    }
}
