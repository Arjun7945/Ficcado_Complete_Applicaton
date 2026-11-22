# Ficcado Website-Data Backend

## Purpose & Overview
`ficcado_website_data` is a dedicated Spring Boot microservice managing customer server-side carts, wishlists, and OTP delivery.

- **Port**: `8082` (Default)
- **Database**: PostgreSQL `ficcado_website_data` (Port 5433)
- **Event Broker**: RabbitMQ (Port 5672)
- **Environment Template**: `infra/env/website-data.env.example`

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
- Server Cart: `GET /api/cart`, `POST /api/cart/items`, `PUT /api/cart/items/{id}`, `DELETE /api/cart/items/{id}`, `DELETE /api/cart`
- Wishlist: `GET /api/wishlist`, `POST /api/wishlist/{itemId}`, `DELETE /api/wishlist/{itemId}`
- OTP Delivery: `POST /api/auth/otp/send`, `POST /api/auth/otp/verify`
- Health: `GET /actuator/health`

## Central Documentation
For detailed architecture and API reference, see [docs/02-architecture.md](../../../docs/02-architecture.md) and [docs/05-api-reference.md](../../../docs/05-api-reference.md).
