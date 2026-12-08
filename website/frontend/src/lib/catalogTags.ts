// =============================================================================
// Catalog cache tags — /src/lib/catalogTags.ts (Phase 2 W2)
// The one list of tags the storefront puts on cached catalog fetches. The CRM backend sends the same
// tags to /api/revalidate after a change, and that route accepts nothing else.
// =============================================================================

export const CATALOG_TAGS = {
  products: 'products',
  categories: 'categories',
  product: (id: number | string) => `product:${id}`,
  reviews: (itemId: number | string) => `reviews:${itemId}`,
} as const;

/** Tags /api/revalidate accepts: the fixed ones and per-item ones with a numeric id. */
export const REVALIDATABLE_TAG = /^(products|categories|product:\d{1,18}|reviews:\d{1,18})$/;

/** How long a cached catalog fetch may live if a revalidation call is ever lost (the safety net). */
export const CATALOG_REVALIDATE_SECONDS = 60;
