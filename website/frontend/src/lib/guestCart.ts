// =============================================================================
// Guest bag rules — /src/lib/guestCart.ts (Phase 2 W1)
// The guest bag lives only in this browser's localStorage. These pure functions decide what may be
// read from it, what may be written to it, and which stored lines are still real catalog products.
// =============================================================================

import type { CartItem, Product } from '@/types';

export const GUEST_CART_STORAGE_KEY = 'ficcado-bag-v3';

/** Who the items currently held in memory belong to. Only a guest's items may be written to localStorage. */
export type CartOwner = 'guest' | 'customer';

export function readGuestCart(storage: Pick<Storage, 'getItem'>): CartItem[] {
  try {
    const parsed: unknown = JSON.parse(storage.getItem(GUEST_CART_STORAGE_KEY) ?? '[]');
    if (!Array.isArray(parsed)) return [];
    return parsed.filter(
      (i): i is CartItem =>
        i !== null &&
        typeof i === 'object' &&
        (typeof i.id === 'number' || typeof i.id === 'string') &&
        typeof i.price === 'number' &&
        typeof i.qty === 'number' &&
        i.qty > 0,
    );
  } catch {
    return [];
  }
}

/**
 * A signed-in customer's items must never reach the guest key: the next visitor on this browser would see them.
 * The owner travels with the items, so the render in which sign-out happens (still holding the customer's
 * items) cannot write them.
 */
export function mayPersistGuestCart(owner: CartOwner | null, isAuthenticated: boolean): boolean {
  return owner === 'guest' && !isAuthenticated;
}

/**
 * Keeps only stored lines whose product is still in the public catalog, with the catalog's current name,
 * slug and price. Stale lines (deleted or hidden products, leftovers from old builds) are dropped.
 */
export function reconcileGuestCart(items: CartItem[], catalog: Product[]): CartItem[] {
  const byId = new Map(catalog.map((p) => [String(p.id), p]));
  return items.flatMap((item) => {
    const product = byId.get(String(item.id));
    if (!product) return [];
    return [{ ...item, id: product.id, name: product.name, slug: product.slug, price: product.price }];
  });
}
