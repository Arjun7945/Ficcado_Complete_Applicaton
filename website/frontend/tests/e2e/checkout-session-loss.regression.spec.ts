// =============================================================================
// Regression suite: Phase1-Issue1 "logged-in users are logged out during checkout"
// tests/e2e/checkout-session-loss.regression.spec.ts
//
// Runs against the LIVE local stack (storefront :3000, gateway :8000, CRM backend, Redis).
// Nothing is mocked: the bug lived in how real cookies, the gateway and the backend interact.
//
// Run:   npx playwright test tests/e2e/checkout-session-loss.regression.spec.ts --project=chromium
// Admin-cookie case (the root cause) also needs CRM admin credentials for http://localhost:3001:
//        E2E_ADMIN_EMAIL=... E2E_ADMIN_PASSWORD=... npx playwright test ...
//
// Each test registers its own throwaway customer (e2e.phase1.*@example.com) in the local DB.
// Do not delete this suite: the bug has already come back once.
// =============================================================================

import { test, expect, type Page, type APIRequestContext, type BrowserContext } from '@playwright/test';

const GATEWAY = process.env.E2E_GATEWAY_URL || 'http://localhost:8000';
const CRM_APP = process.env.E2E_CRM_APP_URL || 'http://localhost:3001';
const SESSION_COOKIE = 'ficcado_customer_session';
const PASSWORD = 'Phase1-Regression!pw';
const API_HEADERS = { 'Content-Type': 'application/json', 'X-Requested-With': 'XMLHttpRequest' };

interface TestCustomer { email: string; name: string }

test.describe.configure({ mode: 'default' }); // independent tests: each makes its own customer
test.skip(({ isMobile }) => isMobile, 'Uses the desktop header sign-in button');
test.setTimeout(240_000); // allows for auth rate-limit waits (see createCustomer)

// The gateway limits /api/customer/auth/* (register, login, /me) to 10 requests/minute per IP
// (auth_limit zone). A full suite run exceeds that, so auth steps wait out a 429 and retry.
const AUTH_RETRY_WAIT_MS = 7_000;
const AUTH_MAX_ATTEMPTS = 12;

/** Creates a customer through an API context that does NOT share cookies with the browser. */
async function createCustomer(request: APIRequestContext): Promise<TestCustomer> {
  const stamp = `${Date.now()}${Math.floor(Math.random() * 1000)}`;
  const customer = { email: `e2e.phase1.${stamp}@example.com`, name: 'Phase One Regression' };
  for (let attempt = 1; ; attempt++) {
    const res = await request.post(`${GATEWAY}/api/customer/auth/register`, {
      headers: API_HEADERS,
      data: { ...customer, phone: `9${stamp.slice(-9)}`, password: PASSWORD },
    });
    if (res.status() === 429 && attempt < AUTH_MAX_ATTEMPTS) {
      await new Promise((r) => setTimeout(r, AUTH_RETRY_WAIT_MS));
      continue;
    }
    expect(res.status(), await res.text()).toBe(201);
    return customer;
  }
}

/** Signs in through the real AuthModal, as a shopper would. */
async function signInViaModal(page: Page, customer: TestCustomer) {
  await page.waitForSelector('#signin-email', { timeout: 10_000 });
  await page.fill('#signin-email', customer.email);
  await page.fill('#signin-password', PASSWORD);
  for (let attempt = 1; attempt <= AUTH_MAX_ATTEMPTS; attempt++) {
    const loginResponse = page.waitForResponse((r) => r.url().endsWith('/api/customer/auth/login'));
    await page.click('#auth-signin-submit');
    if ((await loginResponse).status() !== 429) break;
    await page.waitForTimeout(AUTH_RETRY_WAIT_MS);
  }
  await expect(page.locator('#signin-email')).toBeHidden({ timeout: 10_000 });
}

async function signInFromHome(page: Page, customer: TestCustomer) {
  await page.goto('/');
  await page.click('#desktop-header-auth-btn');
  await signInViaModal(page, customer);
}

/** Adds the first in-stock catalog item to the server cart (the call CartContext.addToCart makes). */
async function addItemToCart(page: Page): Promise<string> {
  const products = await (await page.request.get(`${GATEWAY}/api/public/products`)).json();
  const product = (products.data as Array<{ id: number; name: string; sizes: string[]; inStock: boolean }>)
    .find((p) => p.inStock && p.sizes?.length);
  expect(product, 'catalog needs at least one in-stock product').toBeTruthy();
  const res = await page.request.post(`${GATEWAY}/api/cart/items`, {
    headers: API_HEADERS,
    data: { itemId: product!.id, size: product!.sizes[0], quantity: 1 },
  });
  expect(res.ok(), await res.text()).toBeTruthy();
  return product!.name;
}

async function openCartAndCheckout(page: Page) {
  await page.goto('/');
  await page.locator('button[aria-label*="bag" i]').first().click();
  await page.click('#goto-checkout-btn');
  await page.waitForURL('**/checkout');
}

async function expectOnCheckoutLoggedIn(page: Page) {
  await expect(page.locator('#checkout-page')).toBeVisible({ timeout: 10_000 });
  await expect(page.locator('#checkout-auth-guard')).toHaveCount(0);
  await expect(page.locator('#checkout-verified-account-card')).toBeVisible();
}

async function serverSession(context: BrowserContext) {
  return (await context.request.get(`${GATEWAY}/api/customer/session`, { headers: API_HEADERS })).json();
}

async function addAddress(page: Page, street: string) {
  // With no saved addresses the form opens by itself once the list has loaded; otherwise toggle it.
  const street_ = page.locator('#new-address-street');
  await expect(street_.or(page.locator('#checkout-toggle-add-address-btn')).first()).toBeVisible({ timeout: 10_000 });
  if (!(await street_.isVisible())) {
    await page.click('#checkout-toggle-add-address-btn');
  }
  await page.fill('#new-address-street', street);
  await page.fill('#new-address-city', 'Kochi');
  await page.fill('#new-address-pincode', '682001');
  await page.click('#save-new-address-btn');
}

test.describe('Phase1-Issue1 regression: logged-in user must stay logged in through checkout', () => {
  test('1. logged in → add to cart → Checkout → still logged in, checkout page loads', async ({ page, request }) => {
    const customer = await createCustomer(request);
    await signInFromHome(page, customer);
    await addItemToCart(page);
    await openCartAndCheckout(page);
    await expectOnCheckoutLoggedIn(page);
  });

  test('2. checkout → add a new address → save → still logged in, address saved', async ({ page, request }) => {
    const customer = await createCustomer(request);
    await signInFromHome(page, customer);
    await addItemToCart(page);
    await openCartAndCheckout(page);
    await addAddress(page, '12 MG Road, Ernakulam');
    await expect(page.getByText('Delivery address saved successfully')).toBeVisible();
    await expect(page.locator('[id^="address-card-"]')).toHaveCount(1);
    await expectOnCheckoutLoggedIn(page);
  });

  test('3. checkout → select an existing address → still logged in', async ({ page, request }) => {
    const customer = await createCustomer(request);
    await signInFromHome(page, customer);
    for (const street of ['1 First Street, Kakkanad', '2 Second Street, Edappally']) {
      const res = await page.request.post(`${GATEWAY}/api/customer/profile/addresses`, {
        headers: API_HEADERS,
        data: { address: `${street}, Kochi, Kerala - 682001` },
      });
      expect(res.status()).toBe(201);
    }
    await addItemToCart(page);
    await openCartAndCheckout(page);
    const cards = page.locator('[id^="address-card-"]');
    await expect(cards).toHaveCount(2);
    await cards.nth(1).click();
    await expect(cards.nth(1)).toHaveClass(/border-\[var\(--primary\)\]/);
    await expectOnCheckoutLoggedIn(page);
    expect((await serverSession(page.context())).active).toBe(true);
  });

  test('4. full page reload on checkout and on the address step → still logged in', async ({ page, request }) => {
    const customer = await createCustomer(request);
    await signInFromHome(page, customer);
    await addItemToCart(page);
    await openCartAndCheckout(page);
    await page.reload();
    await expectOnCheckoutLoggedIn(page);
    await addAddress(page, '4 Reload Lane, Vyttila');
    await expect(page.getByText('Delivery address saved successfully')).toBeVisible();
    await page.reload();
    await expectOnCheckoutLoggedIn(page);
    await expect(page.locator('[id^="address-card-"]')).toHaveCount(1);
  });

  test('5. session is refreshed silently: user activity slides the server session, no interruption', async ({ page, request }) => {
    // FICCADO has no access/refresh token pair: the session is an opaque Redis entry with a
    // sliding idle TTL. "Silent refresh" = every user-initiated customer request re-extends it.
    const customer = await createCustomer(request);
    await signInFromHome(page, customer);
    await addItemToCart(page);
    await openCartAndCheckout(page);
    const before = await serverSession(page.context());
    await page.waitForTimeout(4_000);
    const aged = await serverSession(page.context());
    expect(aged.remainingSeconds).toBeLessThan(before.remainingSeconds);
    await page.reload(); // checkout reloads saved addresses: a user-initiated customer request
    await expectOnCheckoutLoggedIn(page);
    const refreshed = await serverSession(page.context());
    expect(refreshed.active).toBe(true);
    expect(refreshed.remainingSeconds).toBeGreaterThan(aged.remainingSeconds);
  });

  test('6. invalid/expired session → sign-in prompt once → back on checkout with cart intact', async ({ page, request }) => {
    const customer = await createCustomer(request);
    await signInFromHome(page, customer);
    const productName = await addItemToCart(page);
    await openCartAndCheckout(page);
    await expectOnCheckoutLoggedIn(page);

    // Simulate a genuinely expired session: the browser still holds a cookie the server rejects.
    await page.context().addCookies([{ name: SESSION_COOKIE, value: 'expired.session.token', domain: 'localhost', path: '/' }]);
    await page.reload();
    await expect(page.locator('#checkout-auth-guard')).toBeVisible({ timeout: 10_000 });
    await expect(page.locator('#checkout-login-trigger-btn')).toHaveCount(1);

    await page.click('#checkout-login-trigger-btn');
    await signInViaModal(page, customer);
    expect(new URL(page.url()).pathname).toBe('/checkout');
    await expectOnCheckoutLoggedIn(page);
    await expect(page.locator('#checkout-order-summary-card')).toContainText(productName);
  });

  test('7. explicit logout → logged out everywhere (server session revoked, other tabs too)', async ({ page, request }) => {
    const customer = await createCustomer(request);
    await signInFromHome(page, customer);
    const otherTab = await page.context().newPage();
    await otherTab.goto('/checkout');
    await expectOnCheckoutLoggedIn(otherTab);

    await page.goto('/account');
    await page.getByRole('button', { name: 'Sign Out' }).click();
    await expect.poll(async () => (await serverSession(page.context())).active).toBe(false);
    await expect(otherTab.locator('#checkout-auth-guard')).toBeVisible({ timeout: 10_000 });
  });

  test('8. address validation error → validation message, NOT logged out', async ({ page, request }) => {
    const customer = await createCustomer(request);
    await signInFromHome(page, customer);
    await addItemToCart(page);
    await openCartAndCheckout(page);
    // Passes the client checks but exceeds the server's 500-character limit → HTTP 400.
    await addAddress(page, `9 ${'Very Long Street Name '.repeat(24)}`);
    await expect(page.getByText('Address cannot exceed 500 characters')).toBeVisible();
    await expect(page.getByText(/session has expired/i)).toHaveCount(0);
    await expectOnCheckoutLoggedIn(page);
    expect((await serverSession(page.context())).active).toBe(true);
  });

  test('ROOT CAUSE: signed in to the CRM admin app in the same browser → checkout still works', async ({ page, request }) => {
    const adminEmail = process.env.E2E_ADMIN_EMAIL;
    const adminPassword = process.env.E2E_ADMIN_PASSWORD;
    test.skip(!adminEmail || !adminPassword, 'Set E2E_ADMIN_EMAIL / E2E_ADMIN_PASSWORD (CRM admin on :3001)');

    // Admin signs in to the CRM app: its "ficcado_session" cookie is stored for host "localhost"
    // and is therefore also sent with every storefront call to the gateway (cookies ignore ports).
    const adminLogin = await page.request.post(`${CRM_APP}/api/auth/login`, {
      headers: { 'Content-Type': 'application/json' },
      data: { email: adminEmail, password: adminPassword },
    });
    expect(adminLogin.ok(), 'CRM admin login failed').toBeTruthy();
    const cookieNames = (await page.context().cookies(GATEWAY)).map((c) => c.name);
    expect(cookieNames).toContain('ficcado_session');

    const customer = await createCustomer(request);
    await signInFromHome(page, customer);
    await addItemToCart(page);
    await openCartAndCheckout(page);
    await expectOnCheckoutLoggedIn(page);
    await addAddress(page, '10 Admin And Shopper Road, Kaloor');
    await expect(page.getByText('Delivery address saved successfully')).toBeVisible();
    await expect(page.getByText(/session has expired/i)).toHaveCount(0);
    await expectOnCheckoutLoggedIn(page);
  });
});
