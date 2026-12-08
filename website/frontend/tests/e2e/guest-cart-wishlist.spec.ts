// =============================================================================
// Phase 2 W1: guests never see dummy, stale or another customer's bag / wishlist items.
// tests/e2e/guest-cart-wishlist.spec.ts
//
// Runs against the LIVE local stack (storefront :3000, gateway :8000, CRM backend, Redis). Nothing is mocked.
// Tests 2-4 need at least one in-stock product in the local catalog; they fail with that message if it is empty.
//
// Run:   npx playwright test tests/e2e/guest-cart-wishlist.spec.ts --project=chromium
// =============================================================================

import { test, expect, type APIRequestContext, type Page } from '@playwright/test';

const GATEWAY = process.env.E2E_GATEWAY_URL || 'http://localhost:8000';
const BAG_KEY = 'ficcado-bag-v3';
const PASSWORD = 'Phase2-W1-Guest!pw';
const API_HEADERS = { 'Content-Type': 'application/json', 'X-Requested-With': 'XMLHttpRequest' };
const AUTH_RETRY_WAIT_MS = 7_000; // the gateway limits auth calls to 10/minute per IP
const AUTH_MAX_ATTEMPTS = 12;
const MISSING_PRODUCT_ID = 987654321;

interface CatalogProduct { id: number; slug: string; name: string; price: number; sizes: string[]; inStock: boolean }

test.describe.configure({ mode: 'default' });
test.skip(({ isMobile }) => isMobile, 'Uses the desktop header bag button');
test.setTimeout(240_000);

async function withAuthRetry(call: () => Promise<{ status(): number; text(): Promise<string> }>, expected: number) {
  for (let attempt = 1; ; attempt++) {
    const res = await call();
    if (res.status() === 429 && attempt < AUTH_MAX_ATTEMPTS) {
      await new Promise((r) => setTimeout(r, AUTH_RETRY_WAIT_MS));
      continue;
    }
    expect(res.status(), await res.text()).toBe(expected);
    return;
  }
}

async function firstProduct(request: APIRequestContext): Promise<CatalogProduct> {
  const body = await (await request.get(`${GATEWAY}/api/public/products`)).json();
  const product = (body.data as CatalogProduct[]).find((p) => p.inStock && p.sizes?.length);
  if (!product) throw new Error('The local catalog has no in-stock product. Add one in the CRM, then rerun.');
  return product;
}

function bagLine(product: Pick<CatalogProduct, 'id' | 'slug' | 'name' | 'price'>, size: string) {
  return { id: product.id, slug: product.slug, name: product.name, price: product.price, qty: 1, size, color: '#000000', flatImg: '' };
}

async function bagButton(page: Page) {
  return page.locator('#desktop-header-cart-btn');
}

async function storedBag(page: Page): Promise<Array<{ id: number }>> {
  return page.evaluate((key) => JSON.parse(localStorage.getItem(key) ?? '[]'), BAG_KEY);
}

/** Registers and signs in a throwaway customer through the browser's own cookie jar. */
async function signInNewCustomer(page: Page) {
  const stamp = `${Date.now()}${Math.floor(Math.random() * 1000)}`;
  const email = `e2e.phase2w1.${stamp}@example.com`;
  await withAuthRetry(() => page.request.post(`${GATEWAY}/api/customer/auth/register`, {
    headers: API_HEADERS,
    data: { email, name: 'Phase Two Guest Test', phone: `9${stamp.slice(-9)}`, password: PASSWORD },
  }), 201);
  await withAuthRetry(() => page.request.post(`${GATEWAY}/api/customer/auth/login`, {
    headers: API_HEADERS,
    data: { email, password: PASSWORD },
  }), 200);
}

test('1. a fresh guest sees an empty bag and an empty wishlist', async ({ page }) => {
  await page.goto('/');
  await expect(await bagButton(page)).toHaveAttribute('aria-label', 'Open bag, 0 items');
  expect(await storedBag(page)).toEqual([]);

  await page.goto('/wishlist');
  await expect(page.getByText('Sign In or Register')).toBeVisible();
  await expect(page.locator('#desktop-header-wishlist-btn')).toHaveAttribute('aria-label', 'Wishlist, 0 items');
});

test('2. a guest sees only the real item they added; stale or dummy lines are dropped', async ({ page }) => {
  const product = await firstProduct(page.request);
  await page.goto('/');
  await page.evaluate(([key, lines]) => localStorage.setItem(key, JSON.stringify(lines)), [
    BAG_KEY,
    [bagLine(product, product.sizes[0]), bagLine({ id: MISSING_PRODUCT_ID, slug: 'sample', name: 'Sample Tee', price: 1 }, 'M')],
  ] as const);
  await page.reload();

  await expect(await bagButton(page)).toHaveAttribute('aria-label', 'Open bag, 1 item');
  await (await bagButton(page)).click();
  await expect(page.locator('#cartDrawer')).toContainText(product.name);
  await expect(page.locator('#cartDrawer')).not.toContainText('Sample Tee');
  expect((await storedBag(page)).map((l) => l.id)).toEqual([product.id]);
});

test("3. after a customer signs out, the guest view shows none of the customer's items", async ({ page }) => {
  const product = await firstProduct(page.request);
  await signInNewCustomer(page);
  const add = await page.request.post(`${GATEWAY}/api/cart/items`, {
    headers: API_HEADERS,
    data: { itemId: product.id, size: product.sizes[0], quantity: 2 },
  });
  expect(add.ok(), await add.text()).toBeTruthy();

  await page.goto('/');
  await expect(await bagButton(page)).toHaveAttribute('aria-label', 'Open bag, 2 items');

  await page.goto('/account');
  await page.getByRole('button', { name: 'Sign Out' }).click();
  await page.goto('/');
  await expect(await bagButton(page)).toHaveAttribute('aria-label', 'Open bag, 0 items');
  expect(await storedBag(page)).toEqual([]);
});

test('4. a guest bag merges into the account on sign-in with no extra items', async ({ page }) => {
  const product = await firstProduct(page.request);
  await page.goto('/');
  await page.evaluate(([key, lines]) => localStorage.setItem(key, JSON.stringify(lines)), [
    BAG_KEY,
    [bagLine(product, product.sizes[0])],
  ] as const);
  await page.reload();
  await expect(await bagButton(page)).toHaveAttribute('aria-label', 'Open bag, 1 item');

  await signInNewCustomer(page);
  await page.reload();
  await expect(await bagButton(page)).toHaveAttribute('aria-label', 'Open bag, 1 item');

  const cart = await (await page.request.get(`${GATEWAY}/api/cart`, { headers: API_HEADERS })).json();
  const items = cart.items as Array<{ itemId: number; quantity: number }>;
  expect(items.map((i) => [i.itemId, i.quantity])).toEqual([[product.id, 1]]);
  expect(await storedBag(page)).toEqual([]);
});
