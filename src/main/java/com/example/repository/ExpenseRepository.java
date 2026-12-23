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

@Repository
public interface ExpenseRepository extends JpaRepository<Expense, Integer>, JpaSpecificationExecutor<Expense>{
	
	boolean existsByCategory_CategoryId(Integer categoryId);
	
    Page<Expense> findByUserUserId(int userId, Pageable pageable);

    @Query(
            value = "SELECT e.* FROM expenses e " +
                    "JOIN categories c ON e.category_id = c.category_id " +
                    "WHERE c.name = :expenseTypeName AND e.user_id = :userId AND e.deleted_at IS NULL",
            nativeQuery = true
        )
	List<Expense> findByExpenseTypeNameAndUser(@Param("expenseTypeName") String expenseTypeName, @Param("userId") Integer userId);
	
    @Query(
            value = "SELECT DISTINCT e.type FROM expenses e WHERE e.type IS NOT NULL AND e.deleted_at IS NULL",
            nativeQuery = true
        )
	List<String> findAllExpenseTypes();
	
    @Query(
            value = "SELECT COALESCE(SUM(COALESCE(e.amount_primary_currency, e.amount)), 0) FROM expenses e " +
                    "WHERE e.date BETWEEN :startDate AND :endDate AND e.user_id = :userId AND e.deleted_at IS NULL",
            nativeQuery = true
            )
	BigDecimal getTotalExpenseAmountBetweenAndUser(@Param("startDate") LocalDate startDate, @Param("endDate") LocalDate endDate, @Param("userId") Integer userId);
	
    @Query(
            value = "SELECT COALESCE(SUM(COALESCE(e.amount_primary_currency, e.amount)), 0) FROM expenses e " +
                    "JOIN categories c ON e.category_id = c.category_id " +
                    "WHERE c.name = :expenseTypeName AND e.user_id = :userId AND e.deleted_at IS NULL",
            nativeQuery = true
            )
	BigDecimal getTotalExpenseAmountByTypeAndUser(@Param("expenseTypeName") String expenseTypeName, @Param("userId") Integer userId);

    @Query(
            value = "SELECT COALESCE(SUM(COALESCE(e.amount_primary_currency, e.amount)), 0) FROM expenses e " +
                    "WHERE EXTRACT(MONTH FROM e.date) = :monthNumber AND e.user_id = :userId AND e.deleted_at IS NULL",
            nativeQuery = true
            )
	BigDecimal getTotalExpenseAmountByMonthAndUser(@Param("monthNumber") Integer monthNumber, @Param("userId") Integer userId);
	
    @Query(
            value = "SELECT COALESCE(SUM(COALESCE(e.amount_primary_currency, e.amount)), 0) FROM expenses e " +
                    "WHERE EXTRACT(YEAR FROM e.date) = :year AND e.user_id = :userId AND e.deleted_at IS NULL",
            nativeQuery = true
            )
	BigDecimal getTotalExpenseAmountByYearAndUser(@Param("year") Integer year, @Param("userId") Integer userId);
	
    @Query(
            value = "SELECT COALESCE(SUM(COALESCE(e.amount_primary_currency, e.amount)), 0) FROM expenses e " +
                    "WHERE EXTRACT(DAY FROM e.date) = :day AND e.user_id = :userId AND e.deleted_at IS NULL",
            nativeQuery = true
            )
	BigDecimal getTotalExpenseAmountByDayAndUser(@Param("day") Integer day, @Param("userId") Integer userId);

    // Leaves the row alone if it was edited after it was read: that edit has already converted it.
    @Modifying
    @Query("UPDATE Expense t SET t.amountPrimaryCurrency = :converted " +
            "WHERE t.id = :id AND t.amount = :amount AND t.currency = :currency AND t.date = :date")
    int updateConvertedAmount(@Param("id") Integer id, @Param("amount") BigDecimal amount, @Param("currency") String currency,
            @Param("date") LocalDate date, @Param("converted") BigDecimal converted);

    @Modifying
    @Query(value = "DELETE FROM expenses WHERE user_id = :userId", nativeQuery = true)
    void hardDeleteAllByUserId(@Param("userId") Integer userId);
}
