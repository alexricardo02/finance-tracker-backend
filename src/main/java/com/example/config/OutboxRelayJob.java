package com.example.config;

import com.example.events.OutboxEventSaved;
import com.example.models.OutboxEvent;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import com.example.repository.OutboxEventRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.scheduling.annotation.Async;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionalEventListener;
import java.util.List;

@Component
@ConditionalOnProperty(name = "app.scheduling.enabled", havingValue = "true", matchIfMissing = true)
public class OutboxRelayJob {

    private static final Logger log = LoggerFactory.getLogger(OutboxRelayJob.class);

    @Autowired
    private OutboxEventRepository outboxEventRepository;

    @Autowired
    private RabbitTemplate rabbitTemplate;

    // On another thread, because the broker may be slow or down and the request has already done its work.
    @Async
    @TransactionalEventListener
    public void relayAfterCommit(OutboxEventSaved saved) {
        processOutboxEvents();
    }

    // Only for events that could not be relayed right after their commit. Every poll wakes the database up,
    // so it runs rarely. Synchronized so that a poll and a commit do not send the same event twice.
    @Scheduled(fixedDelayString = "${app.outbox.poll-interval:1h}")
    public synchronized void processOutboxEvents() {
        List<OutboxEvent> pendingEvents = outboxEventRepository.findByProcessedFalseOrderByCreatedAtAsc();

        for (OutboxEvent event : pendingEvents) {
            try {
            	rabbitTemplate.convertAndSend(RabbitMQConfig.EXCHANGE, RabbitMQConfig.CURRENCY_ROUTING_KEY, event.getPayload());
                
                event.setProcessed(true);
                outboxEventRepository.save(event);
                
            } catch (Exception e) {
                log.warn("Failed to publish outbox event {} to RabbitMQ; it will be retried", event.getId(), e);
            }
        }
    }
}