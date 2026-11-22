# Ficcado Payment Gateway Backend

## Purpose & Overview
`ficcado_payment_gateway_data` is a dedicated Spring Boot microservice orchestrating checkout, Razorpay order creation, payment signature verification, idempotent webhook processing, and transactional outbox event delivery.

- **Port**: `8083` (Default)
- **Database**: PostgreSQL `ficcado_payment_gateway_data` (Port 5433)
- **Event Broker**: RabbitMQ (Port 5672)
- **Environment Template**: `infra/env/payment-gateway.env.example`

## How to Run
```bash
# With Maven wrapper:
./mvnw spring-boot:run
```

## How to Test
```bash
# Execute unit and Testcontainers integration tests:
./mvnw test
```

## Key Endpoints
- Payment Order Creation: `POST /api/v1/payments/create-order`
- Signature Verification: `POST /api/v1/payments/verify`
- Webhook Handler: `POST /api/v1/payments/webhook`
- Transaction Status: `GET /api/v1/payments/order/{razorpayOrderId}`
- Health: `GET /actuator/health`

## Central Documentation
For detailed payment flow sequence and webhook idempotency design, see [docs/07-payments-and-orders.md](../../../docs/07-payments-and-orders.md).
