package com.aps.ficcado_website_data.listener;

import com.aps.ficcado_website_data.config.RabbitMqConfig;
import com.aps.ficcado_website_data.dto.OrderStatusNotificationRequest;
import com.aps.ficcado_website_data.service.OrderNotificationService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.stereotype.Component;

/**
 * RabbitMQ Listener for order notifications in Ficcado Website-Data (VW-013).
 * Processes notifications idempotently via OrderNotificationService.
 * Unhandled exceptions or dead-letter retries route to order.notifications.dlq.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class OrderNotificationListener {

    private final OrderNotificationService orderNotificationService;

    @RabbitListener(queues = RabbitMqConfig.ORDER_NOTIFICATION_QUEUE)
    public void handleOrderNotification(OrderStatusNotificationRequest request) {
        if (request == null || request.transactionId() == null || request.status() == null) {
            log.error("Received null or invalid order status notification via RabbitMQ: {}", request);
            throw new IllegalArgumentException("Invalid order notification payload");
        }

        log.info("Processing order notification via RabbitMQ: transactionId={}, status={}",
                request.transactionId(), request.status());

        orderNotificationService.processOrderStatus(request);
    }
}

