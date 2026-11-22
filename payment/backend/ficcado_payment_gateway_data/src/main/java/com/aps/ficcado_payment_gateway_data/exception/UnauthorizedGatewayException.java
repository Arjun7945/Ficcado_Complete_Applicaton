package com.aps.ficcado_payment_gateway_data.exception;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ResponseStatus;

@ResponseStatus(HttpStatus.UNAUTHORIZED)
public class UnauthorizedGatewayException extends RuntimeException {
    public UnauthorizedGatewayException(String message) {
        super(message);
    }
}

