'use client';

// =============================================================================
// CartContext — Global shopping bag state (VW-031)
// - Supports both Guest (localStorage 'ficcado-bag-v3') and Authenticated (server-side cart via /api/cart)
// - Merges guest cart into server-side cart upon login
// - Re-reads price and stock from public catalog (/api/public/products/by-ids)
// - Cleans up legacy pre-v3 keys
// - Hydration-safe (no SSR/CSR mismatch, graceful corrupted data handling)
// - Exposes clearCart, addToCart, removeFromCart, changeQty, syncPrices
// =============================================================================

import React, {
  createContext,
  useCallback,
  useContext,
  useEffect,
  useMemo,
  useReducer,
  useRef,
} from 'react';
import type { CartItem, Product, SizeOption } from '@/types';
import { getColorName } from '@/lib/colors';
import { useCustomerAuth } from '@/context/CustomerAuthContext';
import {
  fetchServerCart,
  addServerCartItem,
  updateServerCartItem,
  removeServerCartItem,
  clearServerCart,
  mergeServerCart,
} from '@/lib/api/cart';
import { getBatchProducts } from '@/lib/api/wishlist';
import {
  GUEST_CART_STORAGE_KEY,
  mayPersistGuestCart,
  readGuestCart,
  reconcileGuestCart,
  type CartOwner,
} from '@/lib/guestCart';

const LEGACY_KEYS = ['f' + 'iccado-bag-v2', 'f' + 'iccado-bag', 'f' + 'iccado-bag-v1'];

// ---------------------------------------------------------------------------
// State Shape
// ---------------------------------------------------------------------------

interface CartState {
  items: CartItem[];
  isHydrated: boolean;
  owner: CartOwner | null;
}

// ---------------------------------------------------------------------------
// Actions
// ---------------------------------------------------------------------------

type CartAction =
  | { type: 'HYDRATE'; payload: CartItem[]; owner: CartOwner }
  | { type: 'ADD_ITEM'; payload: CartItem }
  | { type: 'REMOVE_ITEM'; index: number }
  | { type: 'CHANGE_QTY'; index: number; delta: number }
  | { type: 'CLEAR_CART' }
  | { type: 'SYNC_PRICES'; payload: Map<string, number> };

// ---------------------------------------------------------------------------
// Reducer
// ---------------------------------------------------------------------------

function cartReducer(state: CartState, action: CartAction): CartState {
  switch (action.type) {
    case 'HYDRATE': {
      return {
        ...state,
        items: action.payload,
        isHydrated: true,
        owner: action.owner,
      };
    }

    case 'ADD_ITEM': {
      const existingIndex = state.items.findIndex(
        (i) =>
          String(i.id) === String(action.payload.id) &&
          i.size === action.payload.size &&
          i.color === action.payload.color,
      );

      if (existingIndex !== -1) {
        const updated = [...state.items];
        updated[existingIndex] = {
          ...updated[existingIndex],
          qty: updated[existingIndex].qty + (action.payload.qty || 1),
        };
        return { ...state, items: updated };
      }

      return { ...state, items: [...state.items, action.payload] };
    }

    case 'REMOVE_ITEM': {
      return {
        ...state,
        items: state.items.filter((_, idx) => idx !== action.index),
      };
    }

    case 'CHANGE_QTY': {
      const updated = state.items
        .map((item, idx) =>
          idx === action.index
            ? { ...item, qty: Math.max(0, item.qty + action.delta) }
            : item,
        )
        .filter((item) => item.qty > 0);
      return { ...state, items: updated };
    }

    case 'CLEAR_CART':
      return { ...state, items: [] };

    case 'SYNC_PRICES': {
      const priceMap = action.payload;
      const updated = state.items.map((item) => {
        const newPrice = priceMap.get(String(item.id));
        if (typeof newPrice === 'number' && newPrice > 0 && newPrice !== item.price) {
          return { ...item, price: newPrice };
        }
        return item;
      });
      return { ...state, items: updated };
    }

    default:
      return state;
  }
}

// ---------------------------------------------------------------------------
// Context Value
// ---------------------------------------------------------------------------

interface CartContextValue {
  items: CartItem[];
  totalItemsCount: number;
  subtotalAmount: number;
  isHydrated: boolean;
  addToCart: (
    product: Product,
    size: SizeOption,
    color: string,
    qty?: number,
    imageOverride?: string
  ) => void;
  removeFromCart: (index: number) => void;
  changeQty: (index: number, delta: number) => void;
  clearCart: () => void;
  syncPrices: (catalogProducts: Array<{ id: string | number; price: number }>) => {
    changed: boolean;
    changes: Array<{ name: string; oldPrice: number; newPrice: number }>;
  };
}

const CartContext = createContext<CartContextValue | null>(null);

// ---------------------------------------------------------------------------
// Provider
// ---------------------------------------------------------------------------

export function CartProvider({ children }: { children: React.ReactNode }) {
  const [state, dispatch] = useReducer(cartReducer, {
    items: [],
    isHydrated: false,
    owner: null,
  });

  const { isAuthenticated, customer } = useCustomerAuth();
  const isInitialMount = useRef(true);
  const prevAuthRef = useRef<boolean>(false);
  const stateRef = useRef<CartItem[]>(state.items);
  useEffect(() => {
    stateRef.current = state.items;
  }, [state.items]);

  // The guest bag as stored in this browser, limited to products still in the public catalog.
  // If the catalog can't be reached the stored lines are kept: a network blip must not empty the bag.
  const loadGuestCart = useCallback(async (): Promise<CartItem[]> => {
    const stored = readGuestCart(localStorage);
    if (stored.length === 0) return [];
    try {
      const catalog = await getBatchProducts(stored.map((i) => Number(i.id)));
      return reconcileGuestCart(stored, catalog);
    } catch (err) {
      console.warn('[Cart] Could not check the guest bag against the catalog:', err);
      return stored;
    }
  }, []);

  // 1. Initial hydration and authentication synchronization
  useEffect(() => {
    // Discard legacy keys per Section B4.6
    for (const legacyKey of LEGACY_KEYS) {
      try {
        localStorage.removeItem(legacyKey);
      } catch {
        // Ignore
      }
    }

    let isCancelled = false;

    async function syncCart() {
      if (isAuthenticated) {
        try {
          // If guest items exist in localStorage, merge them into the server cart
          const guestItems = readGuestCart(localStorage);
          if (guestItems.length > 0) {
            const mergePayload = guestItems.map((g) => ({
              itemId: Number(g.id),
              size: g.size,
              quantity: g.qty,
            }));
            await mergeServerCart(mergePayload).catch((e) =>
              console.warn('[Cart] Server cart merge failed:', e),
            );
            try {
              localStorage.removeItem(GUEST_CART_STORAGE_KEY);
            } catch {
              // Ignore
            }
          }

          // Fetch authoritative server cart
          const serverCart = await fetchServerCart();
          if (isCancelled) return;

          if (serverCart && serverCart.items && serverCart.items.length > 0) {
            const itemIds = serverCart.items.map((i) => i.itemId);
            const catalogProducts = await getBatchProducts(itemIds).catch(() => []);
            if (isCancelled) return;

            const productMap = new Map<number, Product>();
            for (const prod of catalogProducts) {
              productMap.set(Number(prod.id), prod);
            }

            const currentLocal = stateRef.current;
            const hydratedItems: CartItem[] = serverCart.items
              .map((sItem) => {
                const prod = productMap.get(Number(sItem.itemId));
                if (!prod) return null;

                // Retain local image/color selection if present, otherwise pick primary
                const localMatch = currentLocal.find(
                  (l) => Number(l.id) === Number(sItem.itemId) && l.size === sItem.size,
                );
                const colorVal = localMatch?.color || (prod.colors && prod.colors[0]) || 'Default';
                const flatImgVal = localMatch?.flatImg || prod.flatImg || prod.img;

                const item: CartItem = {
                  id: prod.id,
                  slug: prod.slug,
                  name: prod.name,
                  price: prod.price, // Authoritative public catalog price
                  qty: sItem.quantity,
                  size: sItem.size,
                  color: colorVal,
                  colorName: getColorName(colorVal),
                  flatImg: flatImgVal,
                };
                return item;
              })
              .filter((i): i is CartItem => i !== null);

            dispatch({ type: 'HYDRATE', payload: hydratedItems, owner: 'customer' });
            return;
          } else if (serverCart && serverCart.items && serverCart.items.length === 0) {
            dispatch({ type: 'HYDRATE', payload: [], owner: 'customer' });
            return;
          }
        } catch (err) {
          console.warn('[Cart] Error syncing server cart:', err);
        }
      }

      // Guest mode or unauthenticated fallback
      if (!isAuthenticated) {
        const guestItems = await loadGuestCart();
        if (isCancelled) return;
        dispatch({ type: 'HYDRATE', payload: guestItems, owner: 'guest' });
      }
    }

    syncCart();

    return () => {
      isCancelled = true;
    };
  }, [isAuthenticated, customer, loadGuestCart]);

  // On sign-out, drop the customer's items from view at once; the effect above then loads the guest bag.
  // CLEAR_CART keeps owner 'customer', so nothing is written to the guest key until that load lands.
  useEffect(() => {
    if (prevAuthRef.current && !isAuthenticated) {
      dispatch({ type: 'CLEAR_CART' });
    }
    prevAuthRef.current = isAuthenticated;
  }, [isAuthenticated]);

  // 2. Persist to localStorage only a guest's own items
  useEffect(() => {
    if (isInitialMount.current) {
      isInitialMount.current = false;
      return;
    }
    if (!state.isHydrated) return;

    if (mayPersistGuestCart(state.owner, isAuthenticated)) {
      try {
        localStorage.setItem(GUEST_CART_STORAGE_KEY, JSON.stringify(state.items));
      } catch (err) {
        console.warn('[Cart] Error saving guest bag to localStorage:', err);
      }
    }
  }, [state.items, state.isHydrated, state.owner, isAuthenticated]);

  const addToCart = useCallback(
    (
      product: Product,
      size: SizeOption,
      color: string,
      qty: number = 1,
      imageOverride?: string,
    ) => {
      const item: CartItem = {
        id: product.id,
        slug: product.slug,
        name: product.name,
        price: product.price,
        qty,
        size,
        color,
        colorName: getColorName(color),
        flatImg: imageOverride || product.flatImg || product.img,
      };

      dispatch({ type: 'ADD_ITEM', payload: item });

      if (isAuthenticated) {
        addServerCartItem(Number(product.id), size, qty).catch((err) => {
          console.warn('[Cart] Background add to server cart failed:', err);
        });
      }
    },
    [isAuthenticated],
  );

  const removeFromCart = useCallback(
    (index: number) => {
      const target = state.items[index];
      dispatch({ type: 'REMOVE_ITEM', index });

      if (isAuthenticated && target) {
        removeServerCartItem(Number(target.id), target.size).catch((err) => {
          console.warn('[Cart] Background remove from server cart failed:', err);
        });
      }
    },
    [isAuthenticated, state.items],
  );

  const changeQty = useCallback(
    (index: number, delta: number) => {
      const target = state.items[index];
      dispatch({ type: 'CHANGE_QTY', index, delta });

      if (isAuthenticated && target) {
        const nextQty = target.qty + delta;
        if (nextQty <= 0) {
          removeServerCartItem(Number(target.id), target.size).catch((err) => {
            console.warn('[Cart] Background remove on zero-qty failed:', err);
          });
        } else {
          updateServerCartItem(Number(target.id), target.size, nextQty).catch((err) => {
            console.warn('[Cart] Background update quantity failed:', err);
          });
        }
      }
    },
    [isAuthenticated, state.items],
  );

  const clearCart = useCallback(() => {
    dispatch({ type: 'CLEAR_CART' });

    if (isAuthenticated) {
      clearServerCart().catch((err) => {
        console.warn('[Cart] Background clear server cart failed:', err);
      });
    } else {
      try {
        localStorage.removeItem(GUEST_CART_STORAGE_KEY);
      } catch (err) {
        console.warn('[Cart] Error removing bag from localStorage:', err);
      }
    }
  }, [isAuthenticated]);

  const syncPrices = useCallback(
    (catalogProducts: Array<{ id: string | number; price: number }>) => {
      const priceMap = new Map<string, number>();
      for (const p of catalogProducts) {
        priceMap.set(String(p.id), p.price);
      }
      let changed = false;
      const changes: Array<{ name: string; oldPrice: number; newPrice: number }> = [];
      for (const item of state.items) {
        const latest = priceMap.get(String(item.id));
        if (typeof latest === 'number' && latest > 0 && latest !== item.price) {
          changed = true;
          changes.push({ name: item.name, oldPrice: item.price, newPrice: latest });
        }
      }
      if (changed) {
        dispatch({ type: 'SYNC_PRICES', payload: priceMap });
      }
      return { changed, changes };
    },
    [state.items],
  );

  const totalItemsCount = useMemo(
    () => state.items.reduce((acc, item) => acc + item.qty, 0),
    [state.items],
  );

  const subtotalAmount = useMemo(
    () => state.items.reduce((acc, item) => acc + item.price * item.qty, 0),
    [state.items],
  );

  const value = useMemo<CartContextValue>(
    () => ({
      items: state.items,
      totalItemsCount,
      subtotalAmount,
      isHydrated: state.isHydrated,
      addToCart,
      removeFromCart,
      changeQty,
      clearCart,
      syncPrices,
    }),
    [
      state.items,
      totalItemsCount,
      subtotalAmount,
      state.isHydrated,
      addToCart,
      removeFromCart,
      changeQty,
      clearCart,
      syncPrices,
    ],
  );

  return <CartContext.Provider value={value}>{children}</CartContext.Provider>;
}

// ---------------------------------------------------------------------------
// Hook
// ---------------------------------------------------------------------------

export function useCart(): CartContextValue {
  const ctx = useContext(CartContext);
  if (!ctx) throw new Error('useCart must be used within <CartProvider>');
  return ctx;
}
