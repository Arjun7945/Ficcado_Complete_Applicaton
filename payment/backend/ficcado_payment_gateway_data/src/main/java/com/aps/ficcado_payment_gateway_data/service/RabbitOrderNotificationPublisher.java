package com.aps.ficcado_payment_gateway_data.service;

import com.aps.ficcado_payment_gateway_data.config.RabbitMqConfig;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageBuilder;
import org.springframework.amqp.core.MessageDeliveryMode;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;

/**
 * Service for publishing order notifications to RabbitMQ exchange (VW-013).
 * Ensures messages are durable (PERSISTENT) and formatted as JSON with correlation IDs.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class RabbitOrderNotificationPublisher {

    private final RabbitTemplate rabbitTemplate;

    /**
     * Publishes order notification message to the topic exchange.
     *
     * @param routingKey    routing key (e.g., "order.status.completed")
     * @param jsonPayload   JSON serialized event payload
     * @param transactionId transaction correlation ID
     */
    public void publish(String routingKey, String jsonPayload, String transactionId) {
        Message message = MessageBuilder.withBody(jsonPayload.getBytes(StandardCharsets.UTF_8))
                .setContentType(MessageProperties.CONTENT_TYPE_JSON)
                .setContentEncoding("UTF-8")
                .setDeliveryMode(MessageDeliveryMode.PERSISTENT)
                .setCorrelationId(transactionId)
                .build();

        rabbitTemplate.send(RabbitMqConfig.ORDER_EXCHANGE, routingKey, message);
        log.info("Published order notification to exchange='{}' routingKey='{}' [transactionId={}]",
                RabbitMqConfig.ORDER_EXCHANGE, routingKey, transactionId);
    }
}

