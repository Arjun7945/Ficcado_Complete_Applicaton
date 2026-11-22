package com.aps.ficcado_payment_gateway_data.service;

import com.aps.ficcado_payment_gateway_data.config.RabbitMqConfig;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageDeliveryMode;
import org.springframework.amqp.rabbit.core.RabbitTemplate;

import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class RabbitOrderNotificationPublisherTest {

    @Mock
    private RabbitTemplate rabbitTemplate;

    @InjectMocks
    private RabbitOrderNotificationPublisher publisher;

    @Test
    @DisplayName("Should build durable JSON message with correlationId and publish to exchange")
    void testPublishOrderNotification() {
        String routingKey = "order.status.completed";
        String payload = "{\"transactionId\":\"TX-1001\",\"status\":\"COMPLETED\"}";
        String txId = "TX-1001";

        publisher.publish(routingKey, payload, txId);

        ArgumentCaptor<Message> messageCaptor = ArgumentCaptor.forClass(Message.class);
        verify(rabbitTemplate, times(1)).send(
                eq(RabbitMqConfig.ORDER_EXCHANGE),
                eq(routingKey),
                messageCaptor.capture()
        );

        Message sent = messageCaptor.getValue();
        assertNotNull(sent);
        assertEquals("application/json", sent.getMessageProperties().getContentType());
        assertEquals("UTF-8", sent.getMessageProperties().getContentEncoding());
        assertEquals(MessageDeliveryMode.PERSISTENT, sent.getMessageProperties().getDeliveryMode());
        assertEquals(txId, sent.getMessageProperties().getCorrelationId());
        assertEquals(payload, new String(sent.getBody(), StandardCharsets.UTF_8));
    }
}

