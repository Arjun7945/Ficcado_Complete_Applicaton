package com.aps.ficcado_website_data.listener;

import com.aps.ficcado_website_data.dto.OrderStatusNotificationRequest;
import com.aps.ficcado_website_data.service.OrderNotificationService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class OrderNotificationListenerTest {

    @Mock
    private OrderNotificationService orderNotificationService;

    @InjectMocks
    private OrderNotificationListener listener;

    @Test
    @DisplayName("Should process valid order notification request and invoke service")
    void testHandleOrderNotificationSuccess() {
        OrderStatusNotificationRequest request = new OrderStatusNotificationRequest(
                "ORDER_STATUS_CHANGED",
                "TX-1002",
                "order_rzp_123",
                "COMPLETED",
                "FIC-INV-001",
                10L,
                "buyer@example.com",
                "Arjun",
                BigDecimal.valueOf(1999.00),
                null
        );

        listener.handleOrderNotification(request);

        verify(orderNotificationService, times(1)).processOrderStatus(request);
    }

    @Test
    @DisplayName("Should throw IllegalArgumentException when transactionId is null")
    void testHandleOrderNotificationMissingTransactionId() {
        OrderStatusNotificationRequest request = new OrderStatusNotificationRequest(
                "ORDER_STATUS_CHANGED",
                null,
                "order_rzp_123",
                "COMPLETED",
                "FIC-INV-001",
                10L,
                "buyer@example.com",
                "Arjun",
                BigDecimal.valueOf(1999.00),
                null
        );

        assertThrows(IllegalArgumentException.class, () -> listener.handleOrderNotification(request));
        verifyNoInteractions(orderNotificationService);
    }

    @Test
    @DisplayName("Should throw IllegalArgumentException when request payload is null")
    void testHandleOrderNotificationNullPayload() {
        assertThrows(IllegalArgumentException.class, () -> listener.handleOrderNotification(null));
        verifyNoInteractions(orderNotificationService);
    }
}

