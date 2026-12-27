package com.example.service;

import com.example.exceptions.ResourceNotFoundException;
import com.example.exceptions.ServiceBusyException;
import com.example.models.User;
import com.example.repository.ExpenseRepository;
import com.example.repository.IncomeRepository;
import com.example.repository.UserRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Duration;
import java.util.Date;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ExportServiceLimitTest {

    @Mock private IncomeRepository incomeRepository;
    @Mock private ExpenseRepository expenseRepository;
    @Mock private UserRepository userRepository;

    @InjectMocks private ExportService exportService;

    private final ExecutorService threads = Executors.newFixedThreadPool(2);
    private final CountDownLatch firstIsRunning = new CountDownLatch(1);
    private final CountDownLatch finishFirst = new CountDownLatch(1);

    @BeforeEach
    void setUp() {
        User user = new User("john", "john@test.com", "hash", new Date());
        user.setPrimaryCurrency("USD");
        lenient().when(userRepository.findByUsername("john")).thenReturn(Optional.of(user));
    }

    @AfterEach
    void stopThreads() {
        finishFirst.countDown();
        threads.shutdownNow();
    }

    private byte[] export(String format) throws Exception {
        return exportService.export("john", format, null, null, null, null, "EXPENSE");
    }

    private void maxWait(Duration duration) {
        ReflectionTestUtils.setField(exportService, "maxWait", duration);
    }

    private Future<byte[]> startAnExportThatKeepsRunning() throws Exception {
        when(expenseRepository.findAll(any(Specification.class))).thenAnswer(call -> {
            firstIsRunning.countDown();
            finishFirst.await();
            return List.of();
        }).thenReturn(List.of());
        Callable<byte[]> first = () -> export("xlsx");
        Future<byte[]> running = threads.submit(first);
        assertThat(firstIsRunning.await(5, TimeUnit.SECONDS)).isTrue();
        return running;
    }

    @ParameterizedTest
    @ValueSource(strings = {"csv", "xlsx", "pdf"})
    void export_anotherOneRunsLongerThanTheWait_isRefused(String format) throws Exception {
        maxWait(Duration.ofMillis(100));
        Future<byte[]> first = startAnExportThatKeepsRunning();

        assertThatThrownBy(() -> export(format)).isInstanceOf(ServiceBusyException.class);

        verify(expenseRepository, times(1)).findAll(any(Specification.class));
        finishFirst.countDown();
        assertThat(first.get(5, TimeUnit.SECONDS)).isNotEmpty();
        assertThat(export(format)).isNotEmpty();
    }

    @Test
    void export_anotherOneFinishesWithinTheWait_runsAfterIt() throws Exception {
        maxWait(Duration.ofSeconds(20));
        Future<byte[]> first = startAnExportThatKeepsRunning();

        AtomicReference<Thread> waiting = new AtomicReference<>();
        Future<byte[]> second = threads.submit(() -> {
            waiting.set(Thread.currentThread());
            return export("csv");
        });
        await().until(() -> waiting.get() != null && waiting.get().getState() == Thread.State.TIMED_WAITING);
        verify(expenseRepository, times(1)).findAll(any(Specification.class));

        finishFirst.countDown();
        assertThat(first.get(5, TimeUnit.SECONDS)).isNotEmpty();
        assertThat(second.get(5, TimeUnit.SECONDS)).isNotEmpty();
    }

    @Test
    void export_afterFailures_canRunAgain() throws Exception {
        maxWait(Duration.ofMillis(100));
        when(expenseRepository.findAll(any(Specification.class)))
                .thenThrow(new IllegalStateException("query failed"))
                .thenThrow(new OutOfMemoryError("simulated"))
                .thenReturn(List.of());

        assertThatThrownBy(() -> export("xlsx")).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> export("pdf")).isInstanceOf(OutOfMemoryError.class);
        assertThatThrownBy(() -> exportService.export("nobody", "csv", null, null, null, null, "ALL"))
                .isInstanceOf(ResourceNotFoundException.class);

        assertThat(export("xlsx")).isNotEmpty();
    }

    @Test
    void export_interruptedWhileWaiting_isRefusedAndStaysInterrupted() throws Exception {
        maxWait(Duration.ofSeconds(20));
        Future<byte[]> first = startAnExportThatKeepsRunning();

        Thread.currentThread().interrupt();
        assertThatThrownBy(() -> export("csv")).isInstanceOf(ServiceBusyException.class);
        assertThat(Thread.interrupted()).isTrue();

        finishFirst.countDown();
        assertThat(first.get(5, TimeUnit.SECONDS)).isNotEmpty();
        assertThat(export("csv")).isNotEmpty();
    }
}
