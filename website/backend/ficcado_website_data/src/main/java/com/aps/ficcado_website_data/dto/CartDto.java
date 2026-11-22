package com.aps.ficcado_website_data.dto;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

import java.time.Instant;
import java.util.List;

public class CartDto {

    public record CartItemResponse(
        Long id,
        Long itemId,
        String size,
        Integer quantity,
        Instant createdAt,
        Instant updatedAt
    ) {}

    public record CartResponse(
        Long customerId,
        int itemCount,
        int totalQuantity,
        List<CartItemResponse> items,
        Instant updatedAt
    ) {}

    public record AddCartItemRequest(
        @NotNull Long itemId,
        @NotBlank String size,
        @NotNull @Min(1) Integer quantity
    ) {}

    public record UpdateCartItemRequest(
        @NotNull Long itemId,
        @NotBlank String size,
        @NotNull Integer quantity
    ) {}

    public record MergeCartRequest(
        List<AddCartItemRequest> items
    ) {}
}

