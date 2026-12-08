package com.aps.ficcado_crm_backend.service;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Published when something the storefront shows has changed (Phase 2 W2). After the transaction commits,
 * StorefrontRevalidationClient asks the storefront to expire these cache tags. The tag names match the
 * storefront's src/lib/catalogTags.ts.
 */
public record StorefrontChange(Set<String> tags) {

    /** An item, its images or its stock changed: listings, category counts and the item itself. */
    public static StorefrontChange item(Long itemId) {
        Set<String> tags = new LinkedHashSet<>(List.of("products", "categories"));
        if (itemId != null) {
            tags.add("product:" + itemId);
        }
        return new StorefrontChange(tags);
    }

    /** A review changed an item's review list and rating. */
    public static StorefrontChange reviews(Long itemId) {
        return new StorefrontChange(new LinkedHashSet<>(List.of("products", "product:" + itemId, "reviews:" + itemId)));
    }
}
