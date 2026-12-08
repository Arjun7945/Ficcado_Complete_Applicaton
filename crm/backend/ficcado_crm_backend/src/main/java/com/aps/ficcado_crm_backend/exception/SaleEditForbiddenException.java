package com.aps.ficcado_crm_backend.exception;

/** A full edit was attempted on a sale whose source allows only delivery updates (SaleSource policy). */
public class SaleEditForbiddenException extends RuntimeException {
    public SaleEditForbiddenException(String message) {
        super(message);
    }
}
