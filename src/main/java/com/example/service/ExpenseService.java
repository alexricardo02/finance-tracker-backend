package com.example.service;

import com.example.exceptions.BadRequestException;
import com.example.exceptions.ResourceNotFoundException;
import java.math.BigDecimal;
import java.time.LocalDate;



import java.util.ArrayList;
import java.util.List;

import java.util.stream.Collectors;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import io.micrometer.core.instrument.MeterRegistry;
import com.example.dataTransferObjects.ExpenseRequestDTO;
import com.example.dataTransferObjects.ExpenseResponseDTO;
import com.example.dataTransferObjects.PagedResponse;
import com.example.exceptions.ForbiddenResourceException;
import com.example.models.Category;
import com.example.models.Expense;
import com.example.models.PaymentMethod;
import com.example.models.User;
import com.example.repository.CategoryRepository;
import com.example.repository.ExpenseRepository;
import com.example.repository.UserRepository;

import jakarta.persistence.criteria.Predicate;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ExpenseService {
	
	@Autowired
	private ExchangeRateService exchangeRateService;

	@Autowired
	private CategoryRepository categoryRepository;

	@Autowired
	private ExpenseRepository expenseRepository;

	@Autowired
	private CacheService cacheService;

	@Autowired
	UserRepository userRepository;
	
	@Autowired
	private MeterRegistry meterRegistry;

	private ExpenseResponseDTO convertToResponseDTO(Expense expense) {
		ExpenseResponseDTO dto = new ExpenseResponseDTO();
		dto.setId(expense.getExpenseID());
		dto.setAmount(expense.getExpenseAmount());
		dto.setCurrency(expense.getCurrency());
		dto.setDate(expense.getExpenseDate());

		if (expense.getCategory() != null) {
			dto.setCategoryId(expense.getCategory().getCategoryId());
			dto.setCategoryName(expense.getCategory().getName());
		} else {
			dto.setCategoryName(Category.MISSING_LABEL);
		}

		dto.setDescription(expense.getExpenseDescription());
		if (expense.getUser() != null) {
			dto.setUserId(expense.getUser().getUserId());
		}
		dto.setPaymentMethod(expense.getPaymentMethod());
		
		dto.setAmountPrimaryCurrency(expense.getAmountPrimaryCurrency());
		if (expense.getUser() != null) {
		    dto.setPrimaryCurrency(expense.getUser().getPrimaryCurrency());
		}

		return dto;
	}

	@Transactional(readOnly = true)
	public PagedResponse<ExpenseResponseDTO> getFilteredExpenses(String username, LocalDate startDate,
			LocalDate endDate, Long categoryId, PaymentMethod method, int page, int size) {

		Pageable pageable = PageRequest.of(page, size, Sort.by("date", "id").descending());

		Specification<Expense> spec = (root, query, cb) -> {
			List<Predicate> predicates = new ArrayList<>();

			// Links the transaction to the principal.getName() passed from the
			// controller
			predicates.add(cb.equal(root.get("user").get("username"), username));

			if (startDate != null) {
				predicates.add(cb.greaterThanOrEqualTo(root.get("date"), startDate));
			}
			if (endDate != null) {
				predicates.add(cb.lessThanOrEqualTo(root.get("date"), endDate));
			}
			if (categoryId != null) {
				predicates.add(cb.equal(root.get("category").get("categoryId"), categoryId));
			}
			if (method != null) {
				predicates.add(cb.equal(root.get("paymentMethod"), method));
			}

			return cb.and(predicates.toArray(new Predicate[0]));
		};

		Page<ExpenseResponseDTO> expensesPage = expenseRepository.findAll(spec, pageable)
				.map(this::convertToResponseDTO);

		// Explicitly matching the exact 6-parameter constructor of PagedResponse
		// resolves
		// the generic inference failure and maps all pagination metadata accurately.
		return new PagedResponse<>(expensesPage.getContent(), expensesPage.getNumber(), expensesPage.getSize(),
				expensesPage.getTotalElements(), expensesPage.getTotalPages(), expensesPage.isLast());
	}

	private Integer getUserIdByUsername(String username) {

		return userRepository.findByUsername(username).orElseThrow(() -> new ResourceNotFoundException("User not found"))
				.getUserId();
	}

	// @Cacheable(value = "user_expenses", key = "#username + '-' + #page + '-' +
	// #size")
	@Transactional(readOnly = true)
	public PagedResponse<ExpenseResponseDTO> getExpensesForCurrentUserPaginated(String username, int page, int size) {

		User user = userRepository.findByUsername(username)
				.orElseThrow(() -> new ResourceNotFoundException("User not found"));

		Pageable pageable = PageRequest.of(page, size, Sort.by("date", "id").descending());

		Page<Expense> expensesPage = expenseRepository.findByUserUserId(user.getUserId(), pageable);

		List<ExpenseResponseDTO> dtoContent = expensesPage.getContent().stream().map(this::convertToResponseDTO)
				.collect(Collectors.toList());

		return new PagedResponse<>(dtoContent, expensesPage.getNumber(), expensesPage.getSize(),
				expensesPage.getTotalElements(), expensesPage.getTotalPages(), expensesPage.isLast());
	}

	@Transactional
	public ExpenseResponseDTO saveExpense(ExpenseRequestDTO requestDTO, String username) {

		userRepository.lockPrimaryCurrency(username);

		if (requestDTO == null) {
			throw new BadRequestException("Request body is required");
		}

		if (requestDTO.getCategoryId() == null) {
			throw new BadRequestException("CategoryId is required");
		}

		Category category = categoryRepository.findById(requestDTO.getCategoryId())
				.orElseThrow(() -> new ResourceNotFoundException("Category not found"));

		if (!category.isUsableBy(username)) {
			throw new ForbiddenResourceException("Not authorized to use this category");
		}

		Expense expense = new Expense();
		expense.setExpenseAmount(requestDTO.getAmount());
		expense.setCurrency(requestDTO.getCurrency());
		expense.setExpenseDate(requestDTO.getDate());
		expense.setExpenseDescription(requestDTO.getDescription());
		expense.setPaymentMethod(requestDTO.getPaymentMethod());
		expense.setCategory(category);

		User user = userRepository.findByUsername(username)
				.orElseThrow(() -> new ResourceNotFoundException("User not found"));

		expense.setUser(user);
		
		double rate = exchangeRateService.getConversionRate(requestDTO.getCurrency(), user.getPrimaryCurrency(), requestDTO.getDate());
		expense.setAmountPrimaryCurrency(Money.convert(requestDTO.getAmount(), rate));

		Expense savedExpense = expenseRepository.save(expense);
		cacheService.evictUserFinancialCache(username);
		meterRegistry.counter("finance.transactions.created", "type", "expense", "currency", requestDTO.getCurrency()).increment();		cacheService.evictGlobalCache("all_expenses_types", "all");
		return convertToResponseDTO(savedExpense);
	}

	@Transactional(readOnly = true)
	public ExpenseResponseDTO getExpenseById(int id, String username) {
		Expense expense = expenseRepository.findById(id)
				.orElseThrow(() -> new ResourceNotFoundException("Expense not found"));

		if (!expense.getUser().getUsername().equals(username)) {
			throw new ForbiddenResourceException("Not authorized to view this expense");
		}

		return convertToResponseDTO(expense);
	}

	@Transactional
	public void deleteExpense(Integer id, String username) {

		Expense expense = expenseRepository.findById(id)
				.orElseThrow(() -> new ResourceNotFoundException("Expense not found"));

		if (!expense.getUser().getUsername().equals(username)) {
			throw new ForbiddenResourceException("Not authorized to delete this expense");
		}

		expense.setDeletedAt(java.time.Instant.now());
		expense.setDeletedBy(username);
		expenseRepository.save(expense);
		cacheService.evictUserFinancialCache(username);
		cacheService.evictGlobalCache("all_expenses_types", "all");
	}

	@Transactional
	public ExpenseResponseDTO updateExpense(int expenseId, ExpenseRequestDTO requestDTO, String username) {

		userRepository.lockPrimaryCurrency(username);

		Expense existingExpense = expenseRepository.findById(expenseId)
				.orElseThrow(() -> new ResourceNotFoundException("Expense not found"));

		if (!existingExpense.getUser().getUsername().equals(username)) {
			throw new ForbiddenResourceException("Not authorized to edit this expense");
		}

		Category category = categoryRepository.findById(requestDTO.getCategoryId())
				.orElseThrow(() -> new ResourceNotFoundException("Category not found"));

		if (!category.isUsableBy(username)) {
			throw new ForbiddenResourceException("Not authorized to use this category");
		}

		existingExpense.setExpenseAmount(requestDTO.getAmount());
		existingExpense.setCurrency(requestDTO.getCurrency());
		existingExpense.setExpenseDate(requestDTO.getDate());
		existingExpense.setExpenseDescription(requestDTO.getDescription());
		existingExpense.setCategory(category);
		existingExpense.setPaymentMethod(requestDTO.getPaymentMethod());
		
		String primaryCurrency = existingExpense.getUser().getPrimaryCurrency();
		double rate = exchangeRateService.getConversionRate(requestDTO.getCurrency(), primaryCurrency, requestDTO.getDate());
		existingExpense.setAmountPrimaryCurrency(Money.convert(requestDTO.getAmount(), rate));

		Expense updatedExpense = expenseRepository.save(existingExpense);
		cacheService.evictUserFinancialCache(username);
		cacheService.evictGlobalCache("all_expenses_types", "all");
		return convertToResponseDTO(updatedExpense);
	}

	// _v2: entries cached before amounts became BigDecimal hold a Double, which would fail with a
	// ClassCastException after the cache read, where the cache error handler cannot catch it.
	@Cacheable(value = "expenses_type_v2", key = "#username + '_'+ #expenseType")
	public BigDecimal getTotalExpenseAmountByTypeAndUser(String expenseType, String username) {
		return expenseRepository.getTotalExpenseAmountByTypeAndUser(expenseType, getUserIdByUsername(username));
	}

	@Cacheable(value = "expenses_last_7_days_v2", key = "#username + '_' + #today")
	public BigDecimal getTotalExpensesLast7DaysInclusiveAndUser(LocalDate today, String username) {
		LocalDate start = today.minusDays(6);
		LocalDate end = today;
		BigDecimal result = expenseRepository.getTotalExpenseAmountBetweenAndUser(start, end,
				getUserIdByUsername(username));
		return result == null ? BigDecimal.ZERO : result;
	}

	@Cacheable(value = "expenses_last_months_v2", key = "#username + '_' + #today")
	public BigDecimal getTotalExpensesLastMonthsAndUser(LocalDate today, String username) {
		LocalDate start = today.minusMonths(1);
		LocalDate end = today;
		BigDecimal result = expenseRepository.getTotalExpenseAmountBetweenAndUser(start, end,
				getUserIdByUsername(username));
		return result == null ? BigDecimal.ZERO : result;
	}

	@Cacheable(value = "expenses_last_3_months_v2", key = "#username + '_' + #today")
	public BigDecimal getTotalExpensesLast3MonthsAndUser(LocalDate today, String username) {
		LocalDate start = today.minusMonths(3);
		LocalDate end = today;
		BigDecimal result = expenseRepository.getTotalExpenseAmountBetweenAndUser(start, end,
				getUserIdByUsername(username));
		return result == null ? BigDecimal.ZERO : result;
	}

	@Cacheable(value = "expenses_last_6_months_v2", key = "#username + '_' + #today")
	public BigDecimal getTotalExpensesLast6MonthsAndUser(LocalDate today, String username) {
		LocalDate start = today.minusMonths(6);
		LocalDate end = today;
		BigDecimal result = expenseRepository.getTotalExpenseAmountBetweenAndUser(start, end,
				getUserIdByUsername(username));
		return result == null ? BigDecimal.ZERO : result;
	}

	@Cacheable(value = "expenses_last_year_v2", key = "#username + '_' + #today")
	public BigDecimal getTotalExpensesLastYearAndUser(LocalDate today, String username) {
		LocalDate start = today.minusYears(1);
		LocalDate end = today;
		BigDecimal result = expenseRepository.getTotalExpenseAmountBetweenAndUser(start, end,
				getUserIdByUsername(username));
		return result == null ? BigDecimal.ZERO : result;
	}

	// Redis
	@Cacheable(value = "expenses_day_v2", key = "#username + '_'+ #day")
	public BigDecimal getTotalExpenseAmounByDayAndUser(Integer day, String username) {

		if (day == null || day < 1 || day > 31) {
			throw new BadRequestException("Invalid day");
		}

		return expenseRepository.getTotalExpenseAmountByDayAndUser(day, getUserIdByUsername(username));

	}

	// Redis
	@Cacheable(value = "expenses_month_v2", key = "#username + '_' + #month")
	public BigDecimal getTotalExpenseAmounByMonthAndUser(String month, String username) {

		try {
			int monthNumber = java.time.Month.valueOf(month.toUpperCase()).getValue();
			return expenseRepository.getTotalExpenseAmountByMonthAndUser(monthNumber, getUserIdByUsername(username));
		} catch (IllegalArgumentException e) {
			throw new BadRequestException("Invalid month");
		}
	}

	// Redis
	@Cacheable(value = "expenses_year_v2", key = "#username + '_' + #year")
	public BigDecimal getTotalExpenseAmounByYearAndUser(Integer year, String username) {
		if (year == null) {
			throw new BadRequestException("Year is required");
		}
		return expenseRepository.getTotalExpenseAmountByYearAndUser(year, getUserIdByUsername(username));
	}

}
