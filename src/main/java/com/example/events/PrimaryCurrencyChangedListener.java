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
    // user has moved on to another currency, and the row lock keeps them from changing it halfway through.
    @RabbitListener(queues = RabbitMQConfig.CURRENCY_QUEUE)
    @Transactional
    public void onPrimaryCurrencyChanged(PrimaryCurrencyChangedEvent event) {
        boolean stillCurrent = userRepository.findByIdForUpdate(event.getUserId())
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

        incomeRepository.findByUserUserId(event.getUserId(), Pageable.unpaged() )
                .forEach(income -> {
                    double rate = exchangeRateService.getConversionRate(
                            income.getCurrency(), newCurrency, income.getDate());
                    if (keepStoredWithoutRate && isFallback(rate, income.getCurrency(), newCurrency)) return;
                    income.setAmountPrimaryCurrency(Money.convert(income.getAmount(), rate));
                    incomeRepository.save(income);
                });

        expenseRepository.findByUserUserId(event.getUserId(), Pageable.unpaged())
                .forEach(expense -> {
                    double rate = exchangeRateService.getConversionRate(
                            expense.getCurrency(), newCurrency, expense.getExpenseDate());
                    if (keepStoredWithoutRate && isFallback(rate, expense.getCurrency(), newCurrency)) return;
                    expense.setAmountPrimaryCurrency(Money.convert(expense.getExpenseAmount(), rate));
                    expenseRepository.save(expense);
                });

        cacheService.evictUserFinancialCache(event.getUsername());
        log.info("Recalculation finished for user {}", event.getUsername());
     }

    // The FX client answers 1.0 when it has no rate
    private static boolean isFallback(double rate, String from, String to) {
        return rate == 1.0 && !to.equals(from);
    }
 }
