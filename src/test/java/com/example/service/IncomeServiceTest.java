package com.example.service;

import com.example.exceptions.BadRequestException;
import com.example.exceptions.ForbiddenResourceException;
import com.example.exceptions.ResourceNotFoundException;
import com.example.dataTransferObjects.IncomeRequestDTO;
import com.example.dataTransferObjects.IncomeResponseDTO;
import com.example.dataTransferObjects.PagedResponse;
import com.example.models.Category;
import com.example.models.Income;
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
import com.example.repository.IncomeRepository;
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
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class IncomeServiceTest {

    @Mock private CategoryRepository categoryRepository;
    @Mock private IncomeRepository incomeRepository;
    @Mock private UserRepository userRepository;
    @Mock private CacheService cacheService;
    @Mock private ExchangeRateService exchangeRateService;

    @InjectMocks private IncomeService incomeService;

    private User user;
    private Category category;
    private Income income;

    @BeforeEach
    void setUp() {
        // WHY: MeterRegistry is not mocked because Micrometer's default counter()
        // delegates to abstract methods; a real SimpleMeterRegistry avoids NPEs on .increment().
        ReflectionTestUtils.setField(incomeService, "meterRegistry", new SimpleMeterRegistry());

        user = new User("john", "john@test.com", "hash", new Date());
        user.setUser_id(1);

        category = new Category();
        category.setCategoryId(6);
        category.setName("Salary");

        income = new Income();
        income.setIncomeId(10);
        income.setAmount(new BigDecimal("233.0"));
        income.setCurrency("USD");
        income.setDate(LocalDate.of(2026, 7, 5));
        income.setCategory(category);
        income.setUser(user);
        income.setPaymentMethod(PaymentMethod.DEBIT_CARD);
    }

    @Test
    void saveIncome_success() {
        IncomeRequestDTO dto = new IncomeRequestDTO();
        dto.setAmount(new BigDecimal("233.0"));
        dto.setCurrency("USD");
        dto.setDate(LocalDate.of(2026, 7, 5));
        dto.setCategoryId(6);
        dto.setPaymentMethod(PaymentMethod.DEBIT_CARD);

        when(categoryRepository.findById(6)).thenReturn(Optional.of(category));
        when(userRepository.findByUsername("john")).thenReturn(Optional.of(user));
        when(exchangeRateService.getConversionRate(any(), any(), any())).thenReturn(1.0);
        when(incomeRepository.save(any(Income.class))).thenReturn(income);

        IncomeResponseDTO result = incomeService.saveIncome(dto, "john");

        assertThat(result.getIncomeId()).isEqualTo(10);
        assertThat(result.getAmount()).isEqualByComparingTo("233.0");
        verify(cacheService).evictUserFinancialCache("john");
    }

    @Test
    void saveIncome_amountNull_throwsBadRequestException() {
        IncomeRequestDTO dto = new IncomeRequestDTO();
        dto.setAmount(null);

        assertThatThrownBy(() -> incomeService.saveIncome(dto, "john"))
                .isInstanceOf(BadRequestException.class);
    }

    @Test
    void saveIncome_categoryIdNull_throwsBadRequestException() {
        IncomeRequestDTO dto = new IncomeRequestDTO();
        dto.setAmount(new BigDecimal("100.0"));
        dto.setCategoryId(null);

        assertThatThrownBy(() -> incomeService.saveIncome(dto, "john"))
                .isInstanceOf(BadRequestException.class);
    }

    @Test
    void saveIncome_categoryNotFound_throwsResourceNotFoundException() {
        IncomeRequestDTO dto = new IncomeRequestDTO();
        dto.setAmount(new BigDecimal("100.0"));
        dto.setCategoryId(999);

        when(categoryRepository.findById(999)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> incomeService.saveIncome(dto, "john"))
                .isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    void getIncomeById_success() {
        when(incomeRepository.findById(10)).thenReturn(Optional.of(income));

        IncomeResponseDTO result = incomeService.getIncomeById(10, "john");

        assertThat(result.getIncomeId()).isEqualTo(10);
    }

    @Test
    void getIncomeById_notFound_throwsResourceNotFoundException() {
        when(incomeRepository.findById(999)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> incomeService.getIncomeById(999, "john"))
                .isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    void getIncomeById_wrongUser_throwsForbiddenResourceException() {
        when(incomeRepository.findById(10)).thenReturn(Optional.of(income));

        assertThatThrownBy(() -> incomeService.getIncomeById(10, "someoneElse"))
                .isInstanceOf(ForbiddenResourceException.class);
    }

    @Test
    void deleteIncome_success_softDeletes() {
        when(incomeRepository.findById(10)).thenReturn(Optional.of(income));

        incomeService.deleteIncome(10, "john");

        verify(incomeRepository, times(1)).save(income);
        assertThat(income.getDeletedAt()).isNotNull();
        assertThat(income.getDeletedBy()).isEqualTo("john");
        verify(cacheService).evictUserFinancialCache("john");
    }

    @Test
    void deleteIncome_wrongUser_throwsForbiddenResourceException_doesNotDelete() {
        when(incomeRepository.findById(10)).thenReturn(Optional.of(income));

        assertThatThrownBy(() -> incomeService.deleteIncome(10, "intruder"))
                .isInstanceOf(ForbiddenResourceException.class);

        verify(incomeRepository, never()).save(any());
    }

    @Test
    void deleteIncome_notFound_throwsResourceNotFoundException() {
        when(incomeRepository.findById(999)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> incomeService.deleteIncome(999, "john"))
                .isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    void updateIncome_success() {
        IncomeRequestDTO dto = new IncomeRequestDTO();
        dto.setAmount(new BigDecimal("500.0"));
        dto.setDate(LocalDate.of(2026, 8, 1));
        dto.setDescription("updated");
        dto.setCurrency("EUR");
        dto.setCategoryId(6);
        dto.setPaymentMethod(PaymentMethod.CASH);

        when(incomeRepository.findById(10)).thenReturn(Optional.of(income));
        when(categoryRepository.findById(6)).thenReturn(Optional.of(category));
        when(exchangeRateService.getConversionRate(any(), any(), any())).thenReturn(1.0);
        when(incomeRepository.save(any(Income.class))).thenReturn(income);

        IncomeResponseDTO result = incomeService.updateIncome(10, dto, "john");

        assertThat(result).isNotNull();
        verify(cacheService).evictUserFinancialCache("john");
    }

    @Test
    void updateIncome_wrongUser_throwsForbiddenResourceException() {
        IncomeRequestDTO dto = new IncomeRequestDTO();
        when(incomeRepository.findById(10)).thenReturn(Optional.of(income));

        assertThatThrownBy(() -> incomeService.updateIncome(10, dto, "intruder"))
                .isInstanceOf(ForbiddenResourceException.class);
    }

    @Test
    void updateIncome_categoryNotFound_throwsResourceNotFoundException() {
        IncomeRequestDTO dto = new IncomeRequestDTO();
        dto.setCategoryId(999);
        when(incomeRepository.findById(10)).thenReturn(Optional.of(income));
        when(categoryRepository.findById(999)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> incomeService.updateIncome(10, dto, "john"))
                .isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    void getTotalIncomeAmountByMonth_validMonth_returnsAmount() {
        when(userRepository.findByUsername("john")).thenReturn(Optional.of(user));
        when(incomeRepository.getTotalIncomeAmountByMonthAndUser(7, 1)).thenReturn(new BigDecimal("1000.0"));

        BigDecimal result = incomeService.getTotalIncomeAmountByMonth("JULY", "john");

        assertThat(result).isEqualByComparingTo("1000.0");
    }

    @Test
    void getTotalIncomeAmountByMonth_invalidMonth_throwsBadRequestException() {
        assertThatThrownBy(() -> incomeService.getTotalIncomeAmountByMonth("NOTAMONTH", "john"))
                .isInstanceOf(BadRequestException.class);
    }

    @Test
    void getTotalIncomesLast7DaysInclusive_nullResult_returnsZero() {
        when(userRepository.findByUsername("john")).thenReturn(Optional.of(user));
        when(incomeRepository.getTotalIncomeAmountBetweenAndUser(any(), any(), eq(1))).thenReturn(null);

        BigDecimal result = incomeService.getTotalIncomesLast7DaysInclusive(LocalDate.now(), "john");

        assertThat(result).isEqualByComparingTo("0.0");
    }

    @Test
    @SuppressWarnings("unchecked")
    void getFilteredIncomes_returnsPagedResponse() {
        Page<Income> page = new PageImpl<>(List.of(income), PageRequest.of(0, 10), 1);
        when(incomeRepository.findAll(any(Specification.class), any(Pageable.class))).thenReturn(page);

        PagedResponse<IncomeResponseDTO> result = incomeService.getFilteredIncomes(
                "john", LocalDate.of(2026, 1, 1), LocalDate.of(2026, 12, 31), 6L, PaymentMethod.DEBIT_CARD, 0, 10);

        assertThat(result.getContent()).hasSize(1);
        assertThat(result.getContent().get(0).getIncomeId()).isEqualTo(10);
    }

    @Test
    void findByIncomeTypeName_returnsList() {
        when(userRepository.findByUsername("john")).thenReturn(Optional.of(user));
        when(incomeRepository.findByIncomeTypeNameAndUser("Salary", 1)).thenReturn(List.of(income));

        List<IncomeResponseDTO> result = incomeService.findByIncomeTypeName("Salary", "john");

        assertThat(result).hasSize(1);
        assertThat(result.get(0).getIncomeId()).isEqualTo(10);
    }

    @Test
    void getTotalIncomeAmountByType_returnsValue() {
        when(userRepository.findByUsername("john")).thenReturn(Optional.of(user));
        when(incomeRepository.getTotalIncomeAmountByTypeAndUser("Salary", 1)).thenReturn(new BigDecimal("2500.0"));

        BigDecimal result = incomeService.getTotalIncomeAmountByType("Salary", "john");

        assertThat(result).isEqualByComparingTo("2500.0");
    }

    @Test
    void getTotalIncomesLastMonths_returnsValue() {
        when(userRepository.findByUsername("john")).thenReturn(Optional.of(user));
        when(incomeRepository.getTotalIncomeAmountBetweenAndUser(any(), any(), eq(1))).thenReturn(new BigDecimal("1200.0"));

        BigDecimal result = incomeService.getTotalIncomesLastMonths(LocalDate.now(), "john");

        assertThat(result).isEqualByComparingTo("1200.0");
    }

    @Test
    void getTotalIncomesLastMonths_nullReturnsZero() {
        when(userRepository.findByUsername("john")).thenReturn(Optional.of(user));
        when(incomeRepository.getTotalIncomeAmountBetweenAndUser(any(), any(), eq(1))).thenReturn(null);

        BigDecimal result = incomeService.getTotalIncomesLastMonths(LocalDate.now(), "john");

        assertThat(result).isEqualByComparingTo("0.0");
    }

    @Test
    void getTotalIncomesLast3Months_returnsValue() {
        when(userRepository.findByUsername("john")).thenReturn(Optional.of(user));
        when(incomeRepository.getTotalIncomeAmountBetweenAndUser(any(), any(), eq(1))).thenReturn(new BigDecimal("3600.0"));

        BigDecimal result = incomeService.getTotalIncomesLast3Months(LocalDate.now(), "john");

        assertThat(result).isEqualByComparingTo("3600.0");
    }

    @Test
    void getTotalIncomesLast6Months_returnsValue() {
        when(userRepository.findByUsername("john")).thenReturn(Optional.of(user));
        when(incomeRepository.getTotalIncomeAmountBetweenAndUser(any(), any(), eq(1))).thenReturn(new BigDecimal("7200.0"));

        BigDecimal result = incomeService.getTotalIncomesLast6Months(LocalDate.now(), "john");

        assertThat(result).isEqualByComparingTo("7200.0");
    }

    @Test
    void getTotalIncomesLastYear_returnsValue() {
        when(userRepository.findByUsername("john")).thenReturn(Optional.of(user));
        when(incomeRepository.getTotalIncomeAmountBetweenAndUser(any(), any(), eq(1))).thenReturn(new BigDecimal("14400.0"));

        BigDecimal result = incomeService.getTotalIncomesLastYear(LocalDate.now(), "john");

        assertThat(result).isEqualByComparingTo("14400.0");
    }

    @Test
    void getTotalIncomeAmounByDay_validDay_returnsAmount() {
        when(userRepository.findByUsername("john")).thenReturn(Optional.of(user));
        when(incomeRepository.getTotalIncomeAmountByDayAndUser(10, 1)).thenReturn(new BigDecimal("350.0"));

        BigDecimal result = incomeService.getTotalIncomeAmounByDay(10, "john");

        assertThat(result).isEqualByComparingTo("350.0");
    }

    @Test
    void getTotalIncomeAmounByDay_invalidDay_throwsBadRequestException() {
        assertThatThrownBy(() -> incomeService.getTotalIncomeAmounByDay(0, "john"))
                .isInstanceOf(BadRequestException.class);
        assertThatThrownBy(() -> incomeService.getTotalIncomeAmounByDay(32, "john"))
                .isInstanceOf(BadRequestException.class);
        assertThatThrownBy(() -> incomeService.getTotalIncomeAmounByDay(null, "john"))
                .isInstanceOf(BadRequestException.class);
    }

    @Test
    void getTotalIncomeAmountByYear_validYear_returnsAmount() {
        when(userRepository.findByUsername("john")).thenReturn(Optional.of(user));
        when(incomeRepository.getTotalIncomeAmountByYearAndUser(2026, 1)).thenReturn(new BigDecimal("20000.0"));

        BigDecimal result = incomeService.getTotalIncomeAmountByYear(2026, "john");

        assertThat(result).isEqualByComparingTo("20000.0");
    }

    @Test
    void getTotalIncomeAmountByYear_nullYear_throwsBadRequestException() {
        assertThatThrownBy(() -> incomeService.getTotalIncomeAmountByYear(null, "john"))
                .isInstanceOf(BadRequestException.class);
    }
}