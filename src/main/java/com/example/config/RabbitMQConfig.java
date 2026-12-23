package com.example.config;

import org.springframework.amqp.core.*;
import org.springframework.amqp.support.converter.Jackson2JsonMessageConverter;
import org.springframework.amqp.support.converter.MessageConverter;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.lang.reflect.Type;
import java.nio.charset.StandardCharsets;

@Configuration
public class RabbitMQConfig {

    public static final String EXCHANGE = "finance.events";
    public static final String CURRENCY_QUEUE = "finance.currency-changed.queue";
    public static final String CURRENCY_ROUTING_KEY = "currency.changed";

    // Dead Letter Queue: if the consumer fails 3 times, the message is routed here instead of being lost
    public static final String DLQ = "finance.currency-changed.dlq";

    @Bean
    public TopicExchange financeExchange() {
        return new TopicExchange(EXCHANGE);
    }

    @Bean
    public Queue currencyChangedQueue() {
        return QueueBuilder.durable(CURRENCY_QUEUE)
                .withArgument("x-dead-letter-exchange", "")
                .withArgument("x-dead-letter-routing-key", DLQ)
                .build();
    }

    @Bean
    public Queue currencyChangedDlq() {
        return QueueBuilder.durable(DLQ).build();
    }

    @Bean
    public Binding currencyChangedBinding(Queue currencyChangedQueue, TopicExchange financeExchange) {
        return BindingBuilder.bind(currencyChangedQueue).to(financeExchange).with(CURRENCY_ROUTING_KEY);
    }

    @Bean
    public MessageConverter jsonMessageConverter() {
        return new Jackson2JsonMessageConverter() {
            // The outbox stores payloads that are already JSON. Converting them again would send a quoted
            // string, which the consumer cannot turn back into an event.
            @Override
            protected Message createMessage(Object payload, MessageProperties properties, Type genericType) {
                if (!(payload instanceof String json)) {
                    return super.createMessage(payload, properties, genericType);
                }
                byte[] body = json.getBytes(StandardCharsets.UTF_8);
                properties.setContentType(MessageProperties.CONTENT_TYPE_JSON);
                properties.setContentEncoding(StandardCharsets.UTF_8.name());
                properties.setContentLength(body.length);
                return new Message(body, properties);
            }
        };
    }
}