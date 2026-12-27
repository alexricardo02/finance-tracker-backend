package com.example.config;

import com.example.events.OutboxEventSaved;
import com.example.models.OutboxEvent;
import com.example.repository.OutboxEventRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.AmqpConnectException;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.autoconfigure.task.TaskExecutionAutoConfiguration;
import org.springframework.boot.autoconfigure.task.TaskSchedulingAutoConfiguration;
import org.springframework.boot.cache.test.autoconfigure.AutoConfigureCache;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.annotation.Import;
import org.springframework.scheduling.config.FixedDelayTask;
import org.springframework.scheduling.config.ScheduledTaskHolder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Duration;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeast;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;

// The ITs run with scheduling off, which also turns the relay off. Real commits are needed here, so the
// transaction that @DataJpaTest puts around each test is disabled.
@AutoConfigureCache
@DataJpaTest(properties = "app.scheduling.enabled=true")
@ActiveProfiles("test")
@Import(OutboxRelayJob.class)
// The app creates its beans lazily, and this is what makes it create the ones with a schedule at startup.
@ImportAutoConfiguration({TaskExecutionAutoConfiguration.class, TaskSchedulingAutoConfiguration.class})
@Transactional(propagation = Propagation.NOT_SUPPORTED)
class OutboxRelayAfterCommitTest {

    @MockitoBean private RabbitTemplate rabbitTemplate;

    @Autowired private OutboxRelayJob relay;
    @Autowired private OutboxEventRepository outbox;
    @Autowired private ApplicationEventPublisher events;
    @Autowired private TransactionTemplate transactions;
    @Autowired private ScheduledTaskHolder scheduledTasks;

    @AfterEach
    void emptyOutbox() {
        outbox.deleteAll();
    }

    private OutboxEvent save(String payload) {
        OutboxEvent event = outbox.save(new OutboxEvent("PRIMARY_CURRENCY_CHANGED", payload));
        events.publishEvent(new OutboxEventSaved());
        return event;
    }

    private boolean isProcessed(OutboxEvent event) {
        return outbox.findById(event.getId()).orElseThrow().isProcessed();
    }

    @Test
    void committedEvent_isRelayedAtOnceOnAnotherThread() {
        AtomicReference<Thread> sender = new AtomicReference<>();
        doAnswer(call -> {
            sender.set(Thread.currentThread());
            return null;
        }).when(rabbitTemplate).convertAndSend(anyString(), anyString(), eq("committed"));

        OutboxEvent event = transactions.execute(status -> save("committed"));

        await().atMost(Duration.ofSeconds(5)).until(() -> isProcessed(event));
        // A broker that does not answer must not delay the request that saved the event.
        assertThat(sender.get()).isNotSameAs(Thread.currentThread());
    }

    @Test
    void rolledBackEvent_isNeverRelayed() {
        transactions.executeWithoutResult(status -> {
            save("rolled back");
            status.setRollbackOnly();
        });
        // Relayed after it, so by the time this one is out the first would have been too.
        transactions.executeWithoutResult(status -> save("next"));

        verify(rabbitTemplate, timeout(5000)).convertAndSend(anyString(), anyString(), eq("next"));
        verify(rabbitTemplate, never()).convertAndSend(anyString(), anyString(), eq("rolled back"));
    }

    @Test
    void brokerDown_eventStaysPendingForTheFallbackPoll() {
        doThrow(new AmqpConnectException(new RuntimeException("down")))
                .when(rabbitTemplate).convertAndSend(anyString(), anyString(), eq("retry me"));

        OutboxEvent event = transactions.execute(status -> save("retry me"));

        verify(rabbitTemplate, timeout(5000).atLeastOnce()).convertAndSend(anyString(), anyString(), eq("retry me"));
        // What the poll does. It shares a lock with the relay, so it also waits until the first attempt is over.
        relay.processOutboxEvents();
        verify(rabbitTemplate, atLeast(2)).convertAndSend(anyString(), anyString(), eq("retry me"));
        assertThat(isProcessed(event)).isFalse();
    }

    // Polling every few seconds keeps the Neon compute awake and uses up the free quota.
    @Test
    void fallbackPoll_runsOnceAnHourByDefault() {
        assertThat(scheduledTasks.getScheduledTasks()).extracting(task -> task.getTask())
                .filteredOn(task -> task.toString().contains("OutboxRelayJob"))
                .singleElement()
                .satisfies(task -> assertThat(((FixedDelayTask) task).getIntervalDuration()).isEqualTo(Duration.ofHours(1)));
    }
}
