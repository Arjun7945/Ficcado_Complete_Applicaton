// =============================================================================
// Phase 2 W3: order tracking in the profile, against the LIVE local stack (storefront :3000, gateway :8000).
// The CRM-side rules (owner-only access, status and time only, timeline after a CRM change) are covered by
// CustomerOrderTrackingIntegrationTest; this suite checks what the browser shows.
//
// Run: npx playwright test tests/e2e/order-tracking.spec.ts --project=chromium
// =============================================================================

import { test, expect } from '@playwright/test';
import { createCustomer, signInViaModal } from './customerAuth';

test.skip(({ isMobile }) => isMobile, 'Uses the desktop sign-in modal');
test.setTimeout(240_000); // allows for auth rate-limit waits (see createCustomer)

// An id no fresh test customer owns: it either doesn't exist or belongs to someone else, and both must look the same.
const SOMEONE_ELSES_ORDER = '1';

test('a signed-out visitor is asked to sign in, then sees no one else\'s order', async ({ page, browser }) => {
  const customer = await createCustomer((await browser.newContext()).request);

  const orderRequests: number[] = [];
  page.on('response', (r) => {
    if (r.url().includes(`/api/customer/orders/${SOMEONE_ELSES_ORDER}`)) orderRequests.push(r.status());
  });

  await page.goto(`/account/orders/${SOMEONE_ELSES_ORDER}`);
  await expect(page.getByRole('heading', { name: 'Sign in to track your order' })).toBeVisible();
  expect(orderRequests).toEqual([]);

  await page.getByRole('button', { name: 'Sign In', exact: true }).click();
  await signInViaModal(page, customer);

  await expect(page.getByRole('heading', { name: 'Order not found' })).toBeVisible();
  expect(orderRequests).toContain(404);
});

// The root loading.tsx starts streaming before the page runs, so Next keeps status 200 and adds noindex
// (node_modules/next/dist/docs/01-app/03-api-reference/04-functions/not-found.md).
test('an order id that is not a number shows the not-found page', async ({ page }) => {
  await page.goto('/account/orders/not-a-number');
  await expect(page.getByRole('heading', { name: 'Page Not Found' })).toBeVisible();
  await expect(page.locator('meta[name="robots"][content*="noindex"]').first()).toBeAttached();
});
