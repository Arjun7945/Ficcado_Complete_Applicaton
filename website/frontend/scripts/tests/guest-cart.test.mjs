// =============================================================================
// Phase 2 W1: guests never see dummy, stale or another customer's bag items.
// =============================================================================

import { test, describe } from 'node:test';
import assert from 'node:assert/strict';
import {
  GUEST_CART_STORAGE_KEY,
  mayPersistGuestCart,
  readGuestCart,
  reconcileGuestCart,
} from '../../src/lib/guestCart.ts';

function storageWith(value) {
  return { getItem: (key) => (key === GUEST_CART_STORAGE_KEY ? value : null) };
}

const line = (overrides = {}) => ({
  id: 7, slug: 'tee', name: 'Old name', price: 999, qty: 1, size: 'M', color: '#000000', flatImg: '/t.png',
  ...overrides,
});

const product = (overrides = {}) => ({ id: 7, slug: 'tee', name: 'Tee', price: 1299, ...overrides });

describe('readGuestCart', () => {
  test('a fresh browser has an empty bag', () => {
    assert.deepEqual(readGuestCart(storageWith(null)), []);
  });

  test('corrupted or non-array data gives an empty bag', () => {
    assert.deepEqual(readGuestCart(storageWith('{not json')), []);
    assert.deepEqual(readGuestCart(storageWith('{"id":1}')), []);
  });

  test('returns only the well-formed lines the guest stored', () => {
    const stored = [line(), null, { id: 8, price: 'free', qty: 1 }, line({ id: 9, qty: 0 })];
    assert.deepEqual(readGuestCart(storageWith(JSON.stringify(stored))), [line()]);
  });
});

describe('mayPersistGuestCart', () => {
  test("a guest's own items are saved", () => {
    assert.equal(mayPersistGuestCart('guest', false), true);
  });

  test("the render right after sign-out still holds the customer's items and must not save them", () => {
    assert.equal(mayPersistGuestCart('customer', false), false);
  });

  test('nothing is saved before the bag is loaded or while signed in', () => {
    assert.equal(mayPersistGuestCart(null, false), false);
    assert.equal(mayPersistGuestCart('guest', true), false);
    assert.equal(mayPersistGuestCart('customer', true), false);
  });
});

describe('reconcileGuestCart', () => {
  test('drops lines whose product is no longer in the catalog', () => {
    const items = [line(), line({ id: 404, name: 'Sample product' })];
    assert.deepEqual(reconcileGuestCart(items, [product()]).map((i) => i.id), [7]);
  });

  test('takes the current name and price from the catalog and keeps the chosen size, colour and qty', () => {
    const [item] = reconcileGuestCart([line({ qty: 2, size: 'L' })], [product()]);
    assert.equal(item.name, 'Tee');
    assert.equal(item.price, 1299);
    assert.equal(item.qty, 2);
    assert.equal(item.size, 'L');
    assert.equal(item.color, '#000000');
  });

  test('an empty catalog answer leaves an empty bag', () => {
    assert.deepEqual(reconcileGuestCart([line()], []), []);
  });
});
