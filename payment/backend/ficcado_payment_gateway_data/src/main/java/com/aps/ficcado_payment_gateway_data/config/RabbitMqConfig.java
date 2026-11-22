package com.aps.ficcado_payment_gateway_data.config;

import org.springframework.amqp.core.*;
import org.springframework.amqp.rabbit.connection.ConnectionFactory;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.amqp.support.converter.Jackson2JsonMessageConverter;
import org.springframework.amqp.support.converter.MessageConverter;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * RabbitMQ AMQP Configuration for Ficcado Payment Service (VW-013).
 * Declares the topic exchange, primary notification queue, dead-letter exchange (DLX),
 * dead-letter queue (DLQ), bindings, and Jackson JSON serialization.
 */
@Configuration
public class RabbitMqConfig {

    public static final String ORDER_EXCHANGE = "ficcado.order.exchange";
    public static final String ORDER_NOTIFICATION_QUEUE = "order.notifications";
    public static final String ORDER_DLX = "ficcado.order.dlx";
    public static final String ORDER_DLQ = "order.notifications.dlq";
    public static final String ORDER_ROUTING_KEY_PATTERN = "order.status.*";

    @Bean
    public TopicExchange orderExchange() {
        return new TopicExchange(ORDER_EXCHANGE, true, false);
    }

    @Bean
    public DirectExchange orderDlx() {
        return new DirectExchange(ORDER_DLX, true, false);
    }

    @Bean
    public Queue orderNotificationQueue() {
        return QueueBuilder.durable(ORDER_NOTIFICATION_QUEUE)
                .withArgument("x-dead-letter-exchange", ORDER_DLX)
                .withArgument("x-dead-letter-routing-key", ORDER_DLQ)
                .build();
    }

    @Bean
    public Queue orderNotificationDlq() {
        return QueueBuilder.durable(ORDER_DLQ).build();
    }

    @Bean
    public Binding orderNotificationBinding(Queue orderNotificationQueue, TopicExchange orderExchange) {
        return BindingBuilder.bind(orderNotificationQueue)
                .to(orderExchange)
                .with(ORDER_ROUTING_KEY_PATTERN);
    }

    @Bean
    public Binding orderNotificationDlqBinding(Queue orderNotificationDlq, DirectExchange orderDlx) {
        return BindingBuilder.bind(orderNotificationDlq)
                .to(orderDlx)
                .with(ORDER_DLQ);
    }

    @Bean
    public MessageConverter jsonMessageConverter() {
        return new Jackson2JsonMessageConverter();
    }

    @Bean
    public RabbitTemplate rabbitTemplate(ConnectionFactory connectionFactory, MessageConverter jsonMessageConverter) {
        RabbitTemplate template = new RabbitTemplate(connectionFactory);
        template.setMessageConverter(jsonMessageConverter);
        template.setMandatory(true);
        return template;
    }
}

