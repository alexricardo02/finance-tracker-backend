package com.example.service;

import com.example.exceptions.BadRequestException;
import com.example.exceptions.ForbiddenResourceException;
import com.example.exceptions.ResourceNotFoundException;
import com.example.dataTransferObjects.ExpenseRequestDTO;
import com.example.dataTransferObjects.ExpenseResponseDTO;
import com.example.dataTransferObjects.PagedResponse;
import com.example.models.Category;
import com.example.models.Expense;
import com.example.models.PaymentMethod;
import com.example.models.User;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import java.math.BigDecimal;
import java.util.List;
import com.example.repository.CategoryRepository;
import com.example.repository.ExpenseRepository;
import com.example.repository.UserRepository;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.LocalDate;
import java.util.Date;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class ExpenseServiceTest {

    @Mock private ExpenseRepository expenseRepository;
    @Mock private UserRepository userRepository;
    @Mock private CategoryRepository categoryRepository;
    @Mock private CacheService cacheService;
    @Mock private ExchangeRateService exchangeRateService;

    @InjectMocks private ExpenseService expenseService;

    private User user;
    private Expense expense;
    private Category category;

    @BeforeEach
    void setUp() {
        ReflectionTestUtils.setField(expenseService, "meterRegistry", new SimpleMeterRegistry());

        user = new User("john", "john@test.com", "hash", new Date());
        user.setUser_id(1);

        category = new Category("Food", "expense", user);
        category.setCategoryId(1);

        expense = new Expense(20, new BigDecimal("150.0"), "USD", LocalDate.of(2026, 7, 5), category, "Expense", "lunch", PaymentMethod.DEBIT_CARD);
        expense.setUser(user);
    }

    @Test
    void saveExpense_success() {
        ExpenseRequestDTO dto = new ExpenseRequestDTO();
        dto.setAmount(new BigDecimal("150.0"));
        dto.setCurrency("USD");
        dto.setDate(LocalDate.of(2026, 7, 5));
        dto.setCategoryId(1);
        dto.setPaymentMethod(PaymentMethod.DEBIT_CARD);

        when(userRepository.findByUsername("john")).thenReturn(Optional.of(user));
        when(categoryRepository.findById(1)).thenReturn(Optional.of(category));
        when(exchangeRateService.getConversionRate(any(), any(), any())).thenReturn(1.0);
        when(expenseRepository.save(any(Expense.class))).thenReturn(expense);

        ExpenseResponseDTO result = expenseService.saveExpense(dto, "john");

        assertThat(result.getAmount()).isEqualByComparingTo("150.0");
        verify(cacheService).evictUserFinancialCache("john");
        verify(cacheService).evictGlobalCache("all_expenses_types", "all");
    }

    @Test
    void saveExpense_nullRequestDTO_throwsBadRequestException() {
        assertThatThrownBy(() -> expenseService.saveExpense(null, "john"))
                .isInstanceOf(BadRequestException.class);
    }

    @Test
    void saveExpense_nullCategoryId_throwsBadRequestException() {
        ExpenseRequestDTO dto = new ExpenseRequestDTO();
        dto.setAmount(new BigDecimal("100.0"));
        dto.setCategoryId(null);

        assertThatThrownBy(() -> expenseService.saveExpense(dto, "john"))
                .isInstanceOf(BadRequestException.class);
    }

    @Test
    void saveExpense_categoryNotFound_throwsResourceNotFoundException() {
        ExpenseRequestDTO dto = new ExpenseRequestDTO();
        dto.setAmount(new BigDecimal("100.0"));
        dto.setCategoryId(999);

        when(categoryRepository.findById(999)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> expenseService.saveExpense(dto, "john"))
                .isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    void getExpenseById_success() {
        when(expenseRepository.findById(20)).thenReturn(Optional.of(expense));

        ExpenseResponseDTO result = expenseService.getExpenseById(20, "john");

        assertThat(result).isNotNull();
    }

    @Test
    void getExpenseById_notFound_throwsResourceNotFoundException() {
        when(expenseRepository.findById(999)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> expenseService.getExpenseById(999, "john"))
                .isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    void getExpenseById_wrongUser_throwsForbiddenResourceException() {
        when(expenseRepository.findById(20)).thenReturn(Optional.of(expense));

        assertThatThrownBy(() -> expenseService.getExpenseById(20, "intruder"))
                .isInstanceOf(ForbiddenResourceException.class);
    }

    @Test
    void deleteExpense_success_softDeletes() {
        when(expenseRepository.findById(20)).thenReturn(Optional.of(expense));

        expenseService.deleteExpense(20, "john");

        verify(expenseRepository, times(1)).save(expense);
        assertThat(expense.getDeletedAt()).isNotNull();
        verify(cacheService).evictUserFinancialCache("john");
        verify(cacheService).evictGlobalCache("all_expenses_types", "all");
    }

    @Test
    void deleteExpense_wrongUser_throwsForbiddenResourceException() {
        when(expenseRepository.findById(20)).thenReturn(Optional.of(expense));

        assertThatThrownBy(() -> expenseService.deleteExpense(20, "intruder"))
                .isInstanceOf(ForbiddenResourceException.class);

        verify(expenseRepository, never()).save(any());
    }

    @Test
    void updateExpense_success() {
        ExpenseRequestDTO dto = new ExpenseRequestDTO();
        dto.setAmount(new BigDecimal("200.0"));
        dto.setDate(LocalDate.of(2026, 8, 1));
        dto.setCategoryId(1);
        dto.setPaymentMethod(PaymentMethod.CASH);
        dto.setDescription("updated");
        dto.setCurrency("USD");

        when(expenseRepository.findById(20)).thenReturn(Optional.of(expense));
        when(categoryRepository.findById(1)).thenReturn(Optional.of(category));
        when(exchangeRateService.getConversionRate(any(), any(), any())).thenReturn(1.0);
        when(expenseRepository.save(any(Expense.class))).thenReturn(expense);

        ExpenseResponseDTO result = expenseService.updateExpense(20, dto, "john");

        assertThat(result).isNotNull();
    }

    @Test
    void updateExpense_newCurrency_storesCurrencyAndConvertedAmount() {
        ExpenseRequestDTO dto = new ExpenseRequestDTO();
        dto.setAmount(new BigDecimal("200.0"));
        dto.setCurrency("EUR");
        dto.setDate(LocalDate.of(2026, 8, 1));
        dto.setCategoryId(1);
        dto.setPaymentMethod(PaymentMethod.CASH);

        when(expenseRepository.findById(20)).thenReturn(Optional.of(expense));
        when(categoryRepository.findById(1)).thenReturn(Optional.of(category));
        when(exchangeRateService.getConversionRate("EUR", "USD", LocalDate.of(2026, 8, 1))).thenReturn(1.5);
        when(expenseRepository.save(any(Expense.class))).thenAnswer(invocation -> invocation.getArgument(0));

        ExpenseResponseDTO result = expenseService.updateExpense(20, dto, "john");

        assertThat(result.getCurrency()).isEqualTo("EUR");
        assertThat(result.getAmountPrimaryCurrency()).isEqualByComparingTo("300.0");
    }

    @Test
    void updateExpense_wrongUser_throwsForbiddenResourceException() {
        ExpenseRequestDTO dto = new ExpenseRequestDTO();
        when(expenseRepository.findById(20)).thenReturn(Optional.of(expense));

        assertThatThrownBy(() -> expenseService.updateExpense(20, dto, "intruder"))
                .isInstanceOf(ForbiddenResourceException.class);
    }

    @Test
    void getTotalExpenseAmounByMonthAndUser_invalidMonth_throwsBadRequestException() {
        assertThatThrownBy(() -> expenseService.getTotalExpenseAmounByMonthAndUser("NOTAMONTH", "john"))
                .isInstanceOf(BadRequestException.class);
    }

    @Test
    void getTotalExpenseAmounByYearAndUser_nullYear_throwsBadRequestException() {
        assertThatThrownBy(() -> expenseService.getTotalExpenseAmounByYearAndUser(null, "john"))
                .isInstanceOf(BadRequestException.class);
    }

    @Test
    void getTotalExpenseAmounByDayAndUser_invalidDay_throwsBadRequestException() {
        assertThatThrownBy(() -> expenseService.getTotalExpenseAmounByDayAndUser(50, "john"))
                .isInstanceOf(BadRequestException.class);
    }

    @Test
    void getTotalExpenseAmounByDayAndUser_nullDay_throwsBadRequestException() {
        assertThatThrownBy(() -> expenseService.getTotalExpenseAmounByDayAndUser(null, "john"))
                .isInstanceOf(BadRequestException.class);
    }

    @Test
    void getTotalExpenseAmounByDayAndUser_dayBelowOne_throwsBadRequestException() {
        assertThatThrownBy(() -> expenseService.getTotalExpenseAmounByDayAndUser(0, "john"))
                .isInstanceOf(BadRequestException.class);
    }

    @Test
    void getTotalExpenseAmounByDayAndUser_validDay_returnsAmount() {
        when(userRepository.findByUsername("john")).thenReturn(Optional.of(user));
        when(expenseRepository.getTotalExpenseAmountByDayAndUser(15, 1)).thenReturn(new BigDecimal("75.0"));

        BigDecimal result = expenseService.getTotalExpenseAmounByDayAndUser(15, "john");

        assertThat(result).isEqualByComparingTo("75.0");
    }

    @Test
    void getTotalExpenseAmounByMonthAndUser_validMonth_returnsAmount() {
        when(userRepository.findByUsername("john")).thenReturn(Optional.of(user));
        when(expenseRepository.getTotalExpenseAmountByMonthAndUser(7, 1)).thenReturn(new BigDecimal("500.0"));

        BigDecimal result = expenseService.getTotalExpenseAmounByMonthAndUser("JULY", "john");

        assertThat(result).isEqualByComparingTo("500.0");
    }

    @Test
    void getTotalExpenseAmounByYearAndUser_validYear_returnsAmount() {
        when(userRepository.findByUsername("john")).thenReturn(Optional.of(user));
        when(expenseRepository.getTotalExpenseAmountByYearAndUser(2026, 1)).thenReturn(new BigDecimal("5000.0"));

        BigDecimal result = expenseService.getTotalExpenseAmounByYearAndUser(2026, "john");

        assertThat(result).isEqualByComparingTo("5000.0");
    }

    @Test
    @SuppressWarnings("unchecked")
    void getFilteredExpenses_returnsPagedResponse() {
        Page<Expense> page = new PageImpl<>(List.of(expense), PageRequest.of(0, 10), 1);
        when(expenseRepository.findAll(any(Specification.class), any(Pageable.class))).thenReturn(page);

        PagedResponse<ExpenseResponseDTO> result = expenseService.getFilteredExpenses(
                "john", LocalDate.of(2026, 1, 1), LocalDate.of(2026, 12, 31), 1L, PaymentMethod.DEBIT_CARD, 0, 10);

        assertThat(result.getContent()).hasSize(1);
        assertThat(result.getContent().get(0).getId()).isEqualTo(20);
        assertThat(result.getTotalElements()).isEqualTo(1);
    }

    @Test
    void getExpensesForCurrentUserPaginated_success() {
        Page<Expense> page = new PageImpl<>(List.of(expense), PageRequest.of(0, 10), 1);
        when(userRepository.findByUsername("john")).thenReturn(Optional.of(user));
        when(expenseRepository.findByUserUserId(eq(1), any(Pageable.class))).thenReturn(page);

        PagedResponse<ExpenseResponseDTO> result = expenseService.getExpensesForCurrentUserPaginated("john", 0, 10);

        assertThat(result.getContent()).hasSize(1);
        assertThat(result.getContent().get(0).getId()).isEqualTo(20);
    }

    @Test
    void getExpensesForCurrentUserPaginated_userNotFound_throwsResourceNotFoundException() {
        when(userRepository.findByUsername("ghost")).thenReturn(Optional.empty());

        assertThatThrownBy(() -> expenseService.getExpensesForCurrentUserPaginated("ghost", 0, 10))
                .isInstanceOf(ResourceNotFoundException.class)
                .hasMessage("User not found");
    }

    @Test
    void getTotalExpenseAmountByTypeAndUser_returnsValue() {
        when(userRepository.findByUsername("john")).thenReturn(Optional.of(user));
        when(expenseRepository.getTotalExpenseAmountByTypeAndUser("Food", 1)).thenReturn(new BigDecimal("300.0"));

        BigDecimal result = expenseService.getTotalExpenseAmountByTypeAndUser("Food", "john");

        assertThat(result).isEqualByComparingTo("300.0");
    }

    @Test
    void getTotalExpensesLast7DaysInclusiveAndUser_returnsValue() {
        when(userRepository.findByUsername("john")).thenReturn(Optional.of(user));
        when(expenseRepository.getTotalExpenseAmountBetweenAndUser(any(), any(), eq(1))).thenReturn(new BigDecimal("150.0"));

        BigDecimal result = expenseService.getTotalExpensesLast7DaysInclusiveAndUser(LocalDate.now(), "john");

        assertThat(result).isEqualByComparingTo("150.0");
    }

    @Test
    void getTotalExpensesLast7DaysInclusiveAndUser_nullReturnsZero() {
        when(userRepository.findByUsername("john")).thenReturn(Optional.of(user));
        when(expenseRepository.getTotalExpenseAmountBetweenAndUser(any(), any(), eq(1))).thenReturn(null);

        BigDecimal result = expenseService.getTotalExpensesLast7DaysInclusiveAndUser(LocalDate.now(), "john");

        assertThat(result).isEqualByComparingTo("0.0");
    }

    @Test
    void getTotalExpensesLastMonthsAndUser_returnsValue() {
        when(userRepository.findByUsername("john")).thenReturn(Optional.of(user));
        when(expenseRepository.getTotalExpenseAmountBetweenAndUser(any(), any(), eq(1))).thenReturn(new BigDecimal("450.0"));

        BigDecimal result = expenseService.getTotalExpensesLastMonthsAndUser(LocalDate.now(), "john");

        assertThat(result).isEqualByComparingTo("450.0");
    }

    @Test
    void getTotalExpensesLast3MonthsAndUser_returnsValue() {
        when(userRepository.findByUsername("john")).thenReturn(Optional.of(user));
        when(expenseRepository.getTotalExpenseAmountBetweenAndUser(any(), any(), eq(1))).thenReturn(new BigDecimal("900.0"));

        BigDecimal result = expenseService.getTotalExpensesLast3MonthsAndUser(LocalDate.now(), "john");

        assertThat(result).isEqualByComparingTo("900.0");
    }

    @Test
    void getTotalExpensesLast6MonthsAndUser_returnsValue() {
        when(userRepository.findByUsername("john")).thenReturn(Optional.of(user));
        when(expenseRepository.getTotalExpenseAmountBetweenAndUser(any(), any(), eq(1))).thenReturn(new BigDecimal("1800.0"));

        BigDecimal result = expenseService.getTotalExpensesLast6MonthsAndUser(LocalDate.now(), "john");

        assertThat(result).isEqualByComparingTo("1800.0");
    }

    @Test
    void getTotalExpensesLastYearAndUser_returnsValue() {
        when(userRepository.findByUsername("john")).thenReturn(Optional.of(user));
        when(expenseRepository.getTotalExpenseAmountBetweenAndUser(any(), any(), eq(1))).thenReturn(new BigDecimal("3600.0"));

        BigDecimal result = expenseService.getTotalExpensesLastYearAndUser(LocalDate.now(), "john");

        assertThat(result).isEqualByComparingTo("3600.0");
    }
}