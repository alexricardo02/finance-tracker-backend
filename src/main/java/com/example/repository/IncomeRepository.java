package com.example.repository;

import java.math.BigDecimal;
import java.time.LocalDate;
import org.springframework.data.jpa.repository.Modifying;

import java.util.List;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import com.example.models.Expense;
import com.example.models.Income;

@Repository
public interface IncomeRepository extends JpaRepository<Income, Integer>, JpaSpecificationExecutor<Income>{
	
		boolean existsByCategory_CategoryId(Integer categoryId);
	
		Page<Income> findByUserUserId(int userId, Pageable pageable);

		List<Income> findByUserUsername(String username);
	
		@Query(
		        value = "SELECT i.* FROM incomes i " +
		                "JOIN categories c ON i.category_id = c.category_id " +
		                "WHERE c.name = :incomeTypeName AND i.user_id = :userId AND i.deleted_at IS NULL",
		        nativeQuery = true
		    )
		List<Income> findByIncomeTypeNameAndUser(@Param("incomeTypeName") String incomeTypeName, @Param("userId") Integer userId);
	
				@Query(
		        value = "SELECT COALESCE(SUM(COALESCE(i.amount_primary_currency, i.amount)), 0) FROM incomes i " +
		                "JOIN categories c ON i.category_id = c.category_id " +
		                "WHERE c.name = :incomeTypeName AND i.user_id = :userId AND i.deleted_at IS NULL",
		        nativeQuery = true
		        )
		BigDecimal getTotalIncomeAmountByTypeAndUser(@Param("incomeTypeName") String incomeTypeName, @Param("userId") Integer userId);
		
				@Query(
		        value = "SELECT COALESCE(SUM(COALESCE(i.amount_primary_currency, i.amount)), 0) FROM incomes i " +
		                "WHERE EXTRACT(MONTH FROM i.date) = :monthNumber AND i.user_id = :userId AND i.deleted_at IS NULL",
		        nativeQuery = true
		        )
		BigDecimal getTotalIncomeAmountByMonthAndUser(@Param("monthNumber") Integer monthNumber, @Param("userId") Integer userId);
		
		@Query(
		        value = "SELECT COALESCE(SUM(COALESCE(i.amount_primary_currency, i.amount)), 0) FROM incomes i " +
		                "WHERE EXTRACT(YEAR FROM i.date) = :year AND i.user_id = :userId AND i.deleted_at IS NULL",
		        nativeQuery = true
		        )
		BigDecimal getTotalIncomeAmountByYearAndUser(@Param("year") Integer year, @Param("userId") Integer userId);
				
		@Query(
		        value = "SELECT COALESCE(SUM(COALESCE(i.amount_primary_currency, i.amount)), 0) FROM incomes i " +
		                "WHERE EXTRACT(DAY FROM i.date) = :day AND i.user_id = :userId AND i.deleted_at IS NULL",
		        nativeQuery = true
		        )
		BigDecimal getTotalIncomeAmountByDayAndUser(@Param("day") Integer day, @Param("userId") Integer userId);
				
		@Query(
		        value = "SELECT COALESCE(SUM(COALESCE(i.amount_primary_currency, i.amount)), 0) FROM incomes i " +
		                "WHERE i.date BETWEEN :startDate AND :endDate AND i.user_id = :userId AND i.deleted_at IS NULL",
		        nativeQuery = true
		        )
		BigDecimal getTotalIncomeAmountBetweenAndUser(@Param("startDate") LocalDate startDate, @Param("endDate") LocalDate endDate, @Param("userId") Integer userId);

		// Leaves the row alone if it was edited after it was read: that edit has already converted it.
		@Modifying
		@Query("UPDATE Income t SET t.amountPrimaryCurrency = :converted " +
		        "WHERE t.incomeId = :id AND t.amount = :amount AND t.currency = :currency AND t.date = :date")
		int updateConvertedAmount(@Param("id") Integer id, @Param("amount") BigDecimal amount, @Param("currency") String currency,
		        @Param("date") LocalDate date, @Param("converted") BigDecimal converted);

		@Modifying
		@Query(value = "DELETE FROM incomes WHERE user_id = :userId", nativeQuery = true)
		void hardDeleteAllByUserId(@Param("userId") Integer userId);

}
