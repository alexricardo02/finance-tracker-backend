package com.example.events;

import com.example.config.RabbitMQConfig;
import com.example.models.Expense;
import com.example.models.Income;
import com.example.repository.ExpenseRepository;
import com.example.repository.IncomeRepository;
import com.example.repository.UserRepository;
import com.example.service.CacheService;
import com.example.service.ExchangeRateService;
import com.example.service.Money;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.event.EventListener;
import org.springframework.data.domain.Pageable;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

@Component
public class PrimaryCurrencyChangedListener {

    private static final Logger log = LoggerFactory.getLogger(PrimaryCurrencyChangedListener.class);

    @Autowired private IncomeRepository incomeRepository;
    @Autowired private ExpenseRepository expenseRepository;
    @Autowired private ExchangeRateService exchangeRateService;
    @Autowired private CacheService cacheService;
    @Autowired private UserRepository userRepository;

    // The settings request has already recalculated everything, so this is a second pass that repairs amounts
    // stored while the FX provider was down. It must never make them worse: an event can arrive late, when the
    // user has moved on to another currency, and the lock keeps them from changing it halfway through.
    @RabbitListener(queues = RabbitMQConfig.CURRENCY_QUEUE)
    @Transactional
    public void onPrimaryCurrencyChanged(PrimaryCurrencyChangedEvent event) {
        boolean stillCurrent = userRepository.lockPrimaryCurrency(event.getUserId())
                .filter(user -> event.getNewCurrency().equals(user.getPrimaryCurrency()))
                .isPresent();
        if (!stillCurrent) {
            log.info("Ignoring an outdated change to {} for user {}", event.getNewCurrency(), event.getUserId());
            return;
        }
        recalculate(event, true);
    }
    
    // Each transaction is reconverted using the FX rate of ITS OWN date, not today's rate, so historical
    // totals stay accurate.
    @Transactional
    public void recalculate(PrimaryCurrencyChangedEvent event) {
        recalculate(event, false);
    }

    private void recalculate(PrimaryCurrencyChangedEvent event, boolean keepStoredWithoutRate) {
        String newCurrency = event.getNewCurrency();
        log.info("Recalculating amounts to {} for user {}", newCurrency, event.getUsername());

        // Written at the end, so that no row stays locked while waiting for the FX provider
        List<Runnable> updates = new ArrayList<>();
        for (Income income : incomeRepository.findByUserUserId(event.getUserId(), Pageable.unpaged())) {
            convert(income.getAmount(), income.getCurrency(), income.getDate(), income.getAmountPrimaryCurrency(),
                    newCurrency, keepStoredWithoutRate)
                    .ifPresent(converted -> updates.add(() -> incomeRepository.updateConvertedAmount(income.getIncomeId(),
                            income.getAmount(), income.getCurrency(), income.getDate(), converted)));
        }
        for (Expense expense : expenseRepository.findByUserUserId(event.getUserId(), Pageable.unpaged())) {
            convert(expense.getExpenseAmount(), expense.getCurrency(), expense.getExpenseDate(), expense.getAmountPrimaryCurrency(),
                    newCurrency, keepStoredWithoutRate)
                    .ifPresent(converted -> updates.add(() -> expenseRepository.updateConvertedAmount(expense.getExpenseID(),
                            expense.getExpenseAmount(), expense.getCurrency(), expense.getExpenseDate(), converted)));
        }
        updates.forEach(Runnable::run);

        cacheService.evictUserFinancialCache(event.getUsername());
        log.info("Recalculation finished for user {}", event.getUsername());
     }

    // Empty when the stored amount has to stay as it is
    private Optional<BigDecimal> convert(BigDecimal amount, String currency, LocalDate date, BigDecimal stored,
                                         String newCurrency, boolean keepStoredWithoutRate) {
        double rate = exchangeRateService.getConversionRate(currency, newCurrency, date);
        if (keepStoredWithoutRate && isFallback(rate, currency, newCurrency)) {
            return Optional.empty();
        }
        BigDecimal converted = Money.convert(amount, rate);
        return stored != null && stored.compareTo(converted) == 0 ? Optional.empty() : Optional.of(converted);
    }

    // The FX client answers 1.0 when it has no rate
    private static boolean isFallback(double rate, String from, String to) {
        return rate == 1.0 && !to.equals(from);
    }
 }
