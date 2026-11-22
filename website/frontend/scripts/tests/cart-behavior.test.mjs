// =============================================================================
// Behavioral Test Suite: Shopping Bag & Cart Reducer (VW-014)
// Validates state transitions, line aggregation, item removal, and price calculation
// =============================================================================

import { test, describe } from 'node:test';
import assert from 'node:assert/strict';

// Import or recreate pure cart reducer logic matching src/context/CartContext.tsx
function cartReducer(state, action) {
  switch (action.type) {
    case 'HYDRATE':
      return { ...state, items: action.payload, isHydrated: true };
    case 'ADD_ITEM': {
      const existingIndex = state.items.findIndex(
        (i) => String(i.id) === String(action.payload.id) &&
              i.size === action.payload.size &&
              i.color === action.payload.color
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
    case 'REMOVE_ITEM':
      return { ...state, items: state.items.filter((_, idx) => idx !== action.index) };
    case 'CHANGE_QTY': {
      const updated = state.items
        .map((item, idx) =>
          idx === action.index ? { ...item, qty: Math.max(0, item.qty + action.delta) } : item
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
        return newPrice !== undefined ? { ...item, price: newPrice } : item;
      });
      return { ...state, items: updated };
    }
    default:
      return state;
  }
}

function calculateCartTotal(items) {
  return items.reduce((sum, item) => sum + item.price * item.qty, 0);
}

function calculateItemCount(items) {
  return items.reduce((count, item) => count + item.qty, 0);
}

describe('VW-014: Cart Behavior & State Transitions', () => {

  test('Initial state is empty and unhydrated', () => {
    const initialState = { items: [], isHydrated: false };
    assert.strictEqual(initialState.items.length, 0);
    assert.strictEqual(initialState.isHydrated, false);
    assert.strictEqual(calculateCartTotal(initialState.items), 0);
    assert.strictEqual(calculateItemCount(initialState.items), 0);
  });

  test('Adding a new item adds a single line to the bag', () => {
    let state = { items: [], isHydrated: true };
    const item = { id: 1, name: 'The Classic Noir Tee', price: 1499, size: 'M', color: 'Black', qty: 1 };
    state = cartReducer(state, { type: 'ADD_ITEM', payload: item });

    assert.strictEqual(state.items.length, 1);
    assert.strictEqual(state.items[0].id, 1);
    assert.strictEqual(state.items[0].qty, 1);
    assert.strictEqual(calculateCartTotal(state.items), 1499);
    assert.strictEqual(calculateItemCount(state.items), 1);
  });

  test('Adding the exact same product, size and color increments quantity rather than duplicating line', () => {
    let state = { items: [], isHydrated: true };
    const item = { id: 1, name: 'The Classic Noir Tee', price: 1499, size: 'M', color: 'Black', qty: 1 };
    state = cartReducer(state, { type: 'ADD_ITEM', payload: item });
    state = cartReducer(state, { type: 'ADD_ITEM', payload: item });

    assert.strictEqual(state.items.length, 1, 'Must maintain exactly 1 line item');
    assert.strictEqual(state.items[0].qty, 2, 'Quantity must be incremented to 2');
    assert.strictEqual(calculateCartTotal(state.items), 2998);
    assert.strictEqual(calculateItemCount(state.items), 2);
  });

  test('Adding same product with different size creates a separate line item', () => {
    let state = { items: [], isHydrated: true };
    const itemM = { id: 1, name: 'The Classic Noir Tee', price: 1499, size: 'M', color: 'Black', qty: 1 };
    const itemL = { id: 1, name: 'The Classic Noir Tee', price: 1499, size: 'L', color: 'Black', qty: 2 };
    state = cartReducer(state, { type: 'ADD_ITEM', payload: itemM });
    state = cartReducer(state, { type: 'ADD_ITEM', payload: itemL });

    assert.strictEqual(state.items.length, 2, 'Must create 2 distinct line items');
    assert.strictEqual(state.items[0].size, 'M');
    assert.strictEqual(state.items[0].qty, 1);
    assert.strictEqual(state.items[1].size, 'L');
    assert.strictEqual(state.items[1].qty, 2);
    assert.strictEqual(calculateCartTotal(state.items), 1499 * 3);
    assert.strictEqual(calculateItemCount(state.items), 3);
  });

  test('Modifying item quantity with CHANGE_QTY updates totals', () => {
    let state = {
      items: [{ id: 1, name: 'Tee', price: 1000, size: 'M', color: 'Black', qty: 2 }],
      isHydrated: true,
    };

    // Increment
    state = cartReducer(state, { type: 'CHANGE_QTY', index: 0, delta: 1 });
    assert.strictEqual(state.items[0].qty, 3);
    assert.strictEqual(calculateCartTotal(state.items), 3000);

    // Decrement
    state = cartReducer(state, { type: 'CHANGE_QTY', index: 0, delta: -1 });
    assert.strictEqual(state.items[0].qty, 2);
    assert.strictEqual(calculateCartTotal(state.items), 2000);
  });

  test('Decrementing item quantity to zero automatically drops the line item', () => {
    let state = {
      items: [{ id: 1, name: 'Tee', price: 1000, size: 'M', color: 'Black', qty: 1 }],
      isHydrated: true,
    };
    state = cartReducer(state, { type: 'CHANGE_QTY', index: 0, delta: -1 });

    assert.strictEqual(state.items.length, 0, 'Line item must be removed when qty reaches 0');
    assert.strictEqual(calculateCartTotal(state.items), 0);
  });

  test('REMOVE_ITEM deletes specified item at index', () => {
    let state = {
      items: [
        { id: 1, name: 'Tee 1', price: 1000, size: 'M', color: 'Black', qty: 1 },
        { id: 2, name: 'Tee 2', price: 2000, size: 'L', color: 'White', qty: 1 },
      ],
      isHydrated: true,
    };
    state = cartReducer(state, { type: 'REMOVE_ITEM', index: 0 });

    assert.strictEqual(state.items.length, 1);
    assert.strictEqual(state.items[0].id, 2);
    assert.strictEqual(calculateCartTotal(state.items), 2000);
  });

  test('CLEAR_CART empties all items', () => {
    let state = {
      items: [
        { id: 1, name: 'Tee 1', price: 1000, size: 'M', color: 'Black', qty: 2 },
        { id: 2, name: 'Tee 2', price: 1500, size: 'L', color: 'White', qty: 1 },
      ],
      isHydrated: true,
    };
    state = cartReducer(state, { type: 'CLEAR_CART' });

    assert.strictEqual(state.items.length, 0);
    assert.strictEqual(calculateCartTotal(state.items), 0);
  });

  test('SYNC_PRICES updates cached item prices to match catalog updates', () => {
    let state = {
      items: [
        { id: 1, name: 'Tee 1', price: 1499, size: 'M', color: 'Black', qty: 2 },
        { id: 2, name: 'Tee 2', price: 1999, size: 'L', color: 'White', qty: 1 },
      ],
      isHydrated: true,
    };
    const priceMap = new Map();
    priceMap.set('1', 1299); // Price reduced
    priceMap.set('2', 2199); // Price increased

    state = cartReducer(state, { type: 'SYNC_PRICES', payload: priceMap });

    assert.strictEqual(state.items[0].price, 1299);
    assert.strictEqual(state.items[1].price, 2199);
    assert.strictEqual(calculateCartTotal(state.items), (1299 * 2) + 2199);
  });
});

