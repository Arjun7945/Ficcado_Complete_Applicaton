// =============================================================================
// Shared e2e helpers: throwaway storefront customers and sign-in through the real AuthModal.
// Used by the Phase 1 checkout regression suite and the Phase 2 order tracking suite.
// =============================================================================

import { expect, type Page, type APIRequestContext } from '@playwright/test';

export const GATEWAY = process.env.E2E_GATEWAY_URL || 'http://localhost:8000';
export const PASSWORD = 'Phase1-Regression!pw';
export const API_HEADERS = { 'Content-Type': 'application/json', 'X-Requested-With': 'XMLHttpRequest' };

export interface TestCustomer { email: string; name: string }

// The gateway limits /api/customer/auth/* (register, login, /me) to 10 requests/minute per IP
// (auth_limit zone). A full suite run exceeds that, so auth steps wait out a 429 and retry.
const AUTH_RETRY_WAIT_MS = 7_000;
const AUTH_MAX_ATTEMPTS = 12;

/** Creates a customer through an API context that does NOT share cookies with the browser. */
export async function createCustomer(request: APIRequestContext): Promise<TestCustomer> {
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
export async function signInViaModal(page: Page, customer: TestCustomer) {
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
