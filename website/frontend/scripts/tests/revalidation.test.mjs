// =============================================================================
// Phase 2 W2: only the CRM, holding the shared secret, can expire catalog cache tags, and only known ones.
// =============================================================================

import { test, describe } from 'node:test';
import assert from 'node:assert/strict';
import { checkRevalidationRequest } from '../../src/lib/revalidation.ts';

const SECRET = 'a'.repeat(32);

describe('checkRevalidationRequest', () => {
  test('accepts the right secret and known tags, dropping duplicates', () => {
    const result = checkRevalidationRequest(SECRET, SECRET, { tags: ['products', 'product:7', 'categories', 'reviews:7', 'products'] });
    assert.deepEqual(result, { ok: true, tags: ['products', 'product:7', 'categories', 'reviews:7'] });
  });

  test('a wrong or missing secret is 401', () => {
    assert.equal(checkRevalidationRequest('b'.repeat(32), SECRET, { tags: ['products'] }).status, 401);
    assert.equal(checkRevalidationRequest(null, SECRET, { tags: ['products'] }).status, 401);
  });

  test('a storefront without a secret of at least 32 bytes refuses every call', () => {
    assert.equal(checkRevalidationRequest('', undefined, { tags: ['products'] }).status, 503);
    assert.equal(checkRevalidationRequest('short', 'short', { tags: ['products'] }).status, 503);
  });

  test('unknown tags, non-numeric ids and empty or malformed bodies are 400', () => {
    for (const body of [{ tags: ['orders'] }, { tags: ['product:abc'] }, { tags: [] }, { tags: 'products' }, null]) {
      assert.equal(checkRevalidationRequest(SECRET, SECRET, body).status, 400, JSON.stringify(body));
    }
  });
});
