// =============================================================================
// Cart API Client Layer — Server-Side Cart (VW-031)
// Interacts with /api/cart on Ficcado-Website-Data through the NGINX Gateway.
// Authentication: Ambient HttpOnly session cookie validated by gateway auth_request.
// =============================================================================

import { API_CONFIG } from '@/lib/api/config';

const API_BASE_URL = API_CONFIG.gatewayUrl;

export interface ServerCartItem {
  id: number;
  itemId: number;
  size: string;
  quantity: number;
  createdAt: string;
  updatedAt: string;
}

export interface ServerCartResponse {
  customerId: number;
  itemCount: number;
  totalQuantity: number;
  items: ServerCartItem[];
  updatedAt: string;
}

function getCartHeaders(): Record<string, string> {
  return {
    'Accept': 'application/json',
    'Content-Type': 'application/json',
  };
}

/**
 * Fetches server-side cart for the authenticated customer.
 * Returns null if unauthenticated (401).
 */
export async function fetchServerCart(): Promise<ServerCartResponse | null> {
  try {
    const res = await fetch(`${API_BASE_URL}/api/cart`, {
      method: 'GET',
      headers: { 'Accept': 'application/json' },
      credentials: 'include',
      cache: 'no-store',
    });

    if (res.status === 401) {
      return null;
    }

    if (!res.ok) {
      throw new Error(`Failed to load server cart (HTTP ${res.status})`);
    }

    return await res.json();
  } catch (err) {
    console.warn('[Cart API] fetchServerCart error:', err);
    return null;
  }
}

/**
 * Adds an item to the server cart.
 */
export async function addServerCartItem(
  itemId: number,
  size: string,
  quantity: number = 1
): Promise<ServerCartResponse> {
  const res = await fetch(`${API_BASE_URL}/api/cart/items`, {
    method: 'POST',
    headers: getCartHeaders(),
    credentials: 'include',
    body: JSON.stringify({ itemId, size, quantity }),
  });

  if (res.status === 401) {
    throw new Error('UNAUTHORIZED');
  }

  if (!res.ok) {
    const err = await res.json().catch(() => ({}));
    throw new Error(err.message || `Failed to add cart item (HTTP ${res.status})`);
  }

  return await res.json();
}

/**
 * Updates an item's quantity in the server cart.
 */
export async function updateServerCartItem(
  itemId: number,
  size: string,
  quantity: number
): Promise<ServerCartResponse> {
  const res = await fetch(`${API_BASE_URL}/api/cart/items`, {
    method: 'PUT',
    headers: getCartHeaders(),
    credentials: 'include',
    body: JSON.stringify({ itemId, size, quantity }),
  });

  if (res.status === 401) {
    throw new Error('UNAUTHORIZED');
  }

  if (!res.ok) {
    const err = await res.json().catch(() => ({}));
    throw new Error(err.message || `Failed to update cart item (HTTP ${res.status})`);
  }

  return await res.json();
}

/**
 * Removes an item from the server cart.
 */
export async function removeServerCartItem(
  itemId: number,
  size: string
): Promise<ServerCartResponse> {
  const res = await fetch(
    `${API_BASE_URL}/api/cart/items?itemId=${encodeURIComponent(itemId)}&size=${encodeURIComponent(size)}`,
    {
      method: 'DELETE',
      headers: { 'Accept': 'application/json' },
      credentials: 'include',
    }
  );

  if (res.status === 401) {
    throw new Error('UNAUTHORIZED');
  }

  if (!res.ok) {
    const err = await res.json().catch(() => ({}));
    throw new Error(err.message || `Failed to remove cart item (HTTP ${res.status})`);
  }

  return await res.json();
}

/**
 * Clears the entire server-side cart.
 */
export async function clearServerCart(): Promise<ServerCartResponse> {
  const res = await fetch(`${API_BASE_URL}/api/cart`, {
    method: 'DELETE',
    headers: { 'Accept': 'application/json' },
    credentials: 'include',
  });

  if (res.status === 401) {
    throw new Error('UNAUTHORIZED');
  }

  if (!res.ok) {
    const err = await res.json().catch(() => ({}));
    throw new Error(err.message || `Failed to clear cart (HTTP ${res.status})`);
  }

  return await res.json();
}

/**
 * Merges guest items into server cart on customer login.
 */
export async function mergeServerCart(
  items: Array<{ itemId: number; size: string; quantity: number }>
): Promise<ServerCartResponse> {
  const res = await fetch(`${API_BASE_URL}/api/cart/merge`, {
    method: 'POST',
    headers: getCartHeaders(),
    credentials: 'include',
    body: JSON.stringify({ items }),
  });

  if (res.status === 401) {
    throw new Error('UNAUTHORIZED');
  }

  if (!res.ok) {
    const err = await res.json().catch(() => ({}));
    throw new Error(err.message || `Failed to merge cart (HTTP ${res.status})`);
  }

  return await res.json();
}

