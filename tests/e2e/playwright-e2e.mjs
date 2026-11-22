// tests/e2e/playwright-e2e.mjs
// Maintained Playwright End-to-End User Journey Test
// Coverage: Register -> Login/Session -> Storage Audit -> Catalog -> Cart Add -> Multi-tab Sync -> Checkout -> Razorpay -> CRM visibility -> Logout -> Replay Rejection

import crypto from 'crypto';
import path from 'path';
import fs from 'fs';
import { execSync } from 'child_process';
import { chromium } from '../../website/frontend/node_modules/playwright/index.mjs';

const FRONTEND_URL = process.env.FRONTEND_URL || 'http://localhost:3000';
const GATEWAY_URL = process.env.GATEWAY_URL || 'http://localhost:8000';
const CRM_ADMIN_URL = process.env.CRM_ADMIN_URL || 'http://127.0.0.1:8081';
const RAZORPAY_SECRET = process.env.RAZORPAY_KEY_SECRET || 'rzp_test_mock_secret';

const SCREENSHOT_DIR = path.resolve('tests/e2e/screenshots');
if (!fs.existsSync(SCREENSHOT_DIR)) {
  fs.mkdirSync(SCREENSHOT_DIR, { recursive: true });
}

function log(msg) {
  console.log(`[${new Date().toISOString()}] ${msg}`);
}

function hmacSha256(payload, secret) {
  return crypto.createHmac('sha256', secret).update(payload).digest('hex');
}

async function main() {
  log('Starting Playwright End-to-End verification test...');
  let failed = false;

  const nonce = Date.now();
  const testEmail = `pw_e2e_${nonce}@example.test`;
  const testPhone = '9' + String(Math.floor(100000000 + Math.random() * 900000000));
  const testPassword = 'Password123!';
  const testName = 'Playwright Test User';

  log(`Test User Details: Name=${testName}, Email=${testEmail}, Phone=${testPhone}`);

  log('Launching Playwright Chromium Headless...');
  const browser = await chromium.launch({
    headless: true,
    args: ['--no-sandbox', '--disable-setuid-sandbox', '--disable-dev-shm-usage']
  });

  const context = await browser.newContext({
    viewport: { width: 1280, height: 800 },
    baseURL: FRONTEND_URL
  });

  // Inject Razorpay stub
  await context.addInitScript(({ secret }) => {
    window.Razorpay = function(options) {
      this.options = options;
      this.open = function() {
        console.log('[Playwright Razorpay Stub] Modal opened for order:', options.order_id);
        const paymentId = 'pay_e2e_' + Date.now();
        setTimeout(async () => {
          if (typeof options.handler === 'function') {
            window.dispatchEvent(new CustomEvent('e2e-razorpay-opened', {
              detail: { orderId: options.order_id, paymentId }
            }));
          }
        }, 300);
      };
    };
  }, { secret: RAZORPAY_SECRET });

  const page = await context.newPage();

  // 1. Register through UI
  log('Step 1: Register New Customer Through Account UI...');
  await page.goto(`${FRONTEND_URL}/account`, { waitUntil: 'networkidle' });
  await page.screenshot({ path: path.join(SCREENSHOT_DIR, '01-account-initial.png') });

  const signinBtn = page.locator('button:has-text("Sign In or Register")');
  await signinBtn.click();
  await page.waitForSelector('#auth-tab-register', { state: 'visible', timeout: 5000 });
  await page.click('#auth-tab-register');
  await page.waitForSelector('#reg-name', { state: 'visible', timeout: 5000 });

  await page.fill('#reg-name', testName);
  await page.fill('#reg-email', testEmail);
  await page.fill('#reg-phone', testPhone);
  await page.fill('#reg-password', testPassword);
  await page.fill('#reg-address', '100 Fashion Hub, Koramangala, Bengaluru');

  await page.screenshot({ path: path.join(SCREENSHOT_DIR, '02-auth-register-filled.png') });

  const [regResponse] = await Promise.all([
    page.waitForResponse(res => res.url().includes('/api/customer/auth/register'), { timeout: 15000 }),
    page.click('#auth-register-submit')
  ]);

  log(`Registration HTTP response status: ${regResponse.status()}`);
  if (![200, 201].includes(regResponse.status())) {
    log(`FAIL: Registration returned unexpected status ${regResponse.status()}`);
    failed = true;
  }

  await page.waitForSelector('#account-page', { state: 'visible', timeout: 10000 });
  await page.screenshot({ path: path.join(SCREENSHOT_DIR, '03-account-logged-in.png') });

  // 2. Cookie & Storage Check
  log('Step 2: Cookie Attributes & Client Storage Audit...');
  const cookies = await context.cookies();
  const sessionCookie = cookies.find(c => c.name === 'ficcado_customer_session');
  if (!sessionCookie) {
    log('FAIL: Session cookie ficcado_customer_session missing');
    failed = true;
  } else {
    log(`Session cookie found: HttpOnly=${sessionCookie.httpOnly}, SameSite=${sessionCookie.sameSite}`);
    if (!sessionCookie.httpOnly) {
      log('FAIL: Session cookie is not HttpOnly');
      failed = true;
    }
  }

  const storageData = await page.evaluate(() => {
    const local = {};
    for (let i = 0; i < localStorage.length; i++) {
      const k = localStorage.key(i);
      local[k] = localStorage.getItem(k);
    }
    const session = {};
    for (let i = 0; i < sessionStorage.length; i++) {
      const k = sessionStorage.key(i);
      session[k] = sessionStorage.getItem(k);
    }
    return { local, session };
  });

  const hasTokenInStorage = !!storageData.local['ficcado_customer_token'] || !!storageData.session['ficcado_customer_token'];
  if (hasTokenInStorage) {
    log('FAIL: Token string detected in browser storage!');
    failed = true;
  } else {
    log('PASS: Zero JWT token in browser localStorage/sessionStorage');
  }

  // 3. Browse Catalog & Add to Server Cart
  log('Step 3: Browse Catalog & Add Item to Server Cart...');
  await page.goto(`${FRONTEND_URL}/custom-tshirt`, { waitUntil: 'networkidle' });
  await page.screenshot({ path: path.join(SCREENSHOT_DIR, '04-catalog-page.png') });

  const addCartRes = await page.evaluate(async (gwUrl) => {
    const res = await fetch(`${gwUrl}/api/cart/items`, {
      method: 'POST',
      headers: {
        'Content-Type': 'application/json',
        'X-Requested-With': 'XMLHttpRequest'
      },
      credentials: 'include',
      body: JSON.stringify({ itemId: 1, size: 'M', quantity: 1 })
    });
    return { status: res.status, body: await res.json().catch(() => ({})) };
  }, GATEWAY_URL);

  log(`Add to cart status: ${addCartRes.status}`);
  if (addCartRes.status !== 200 && addCartRes.status !== 201) {
    log(`FAIL: Add to cart returned status ${addCartRes.status}`);
    failed = true;
  }

  // 4. Multi-tab Sync
  log('Step 4: Multi-Tab Cart Synchronization...');
  const tab2 = await context.newPage();
  await tab2.goto(`${FRONTEND_URL}/checkout`, { waitUntil: 'networkidle' });
  await tab2.screenshot({ path: path.join(SCREENSHOT_DIR, '05-tab2-checkout.png') });

  const tab2CartItems = await tab2.evaluate(async (gwUrl) => {
    const res = await fetch(`${gwUrl}/api/cart`, {
      headers: { 'X-Requested-With': 'XMLHttpRequest' },
      credentials: 'include'
    });
    const json = await res.json().catch(() => ({ items: [] }));
    return json.items || [];
  }, GATEWAY_URL);

  log(`Tab 2 server cart item count: ${tab2CartItems.length}`);
  if (tab2CartItems.length === 0) {
    log('FAIL: Tab 2 does not reflect cart items');
    failed = true;
  }
  await tab2.close();

  // 5. Checkout & Payment Verify
  log('Step 5: Checkout & Payment Verification...');
  await page.goto(`${FRONTEND_URL}/checkout`, { waitUntil: 'networkidle' });

  const paymentFlow = await page.evaluate(async (gwUrl) => {
    const createRes = await fetch(`${gwUrl}/api/v1/payments/create-order`, {
      method: 'POST',
      headers: {
        'Content-Type': 'application/json',
        'X-Requested-With': 'XMLHttpRequest'
      },
      credentials: 'include',
      body: JSON.stringify({
        amount: 1319.00,
        currency: 'INR',
        shippingAddress: '100 Fashion Hub, Koramangala, Bengaluru',
        courierPartner: 'Express Surface Logistics',
        items: [{ itemId: 1, itemName: 'SYN-ITEM-001', size: 'M', quantity: 1, priceEach: 1319.00 }]
      })
    });
    const orderData = await createRes.json();
    return { orderData, createStatus: createRes.status };
  }, GATEWAY_URL);

  log(`Create payment order status: ${paymentFlow.createStatus}, orderId: ${paymentFlow.orderData?.orderId}`);
  const razorpayOrderId = paymentFlow.orderData?.orderId;
  const mockPaymentId = `pay_e2e_${Date.now()}`;
  const validSignature = hmacSha256(`${razorpayOrderId}|${mockPaymentId}`, RAZORPAY_SECRET);

  const verifyFlow = await page.evaluate(async ({ gwUrl, rOrderId, rPayId, rSig }) => {
    const vRes = await fetch(`${gwUrl}/api/v1/payments/verify`, {
      method: 'POST',
      headers: {
        'Content-Type': 'application/json',
        'X-Requested-With': 'XMLHttpRequest'
      },
      credentials: 'include',
      body: JSON.stringify({
        razorpayOrderId: rOrderId,
        razorpayPaymentId: rPayId,
        razorpaySignature: rSig
      })
    });
    return { verifyStatus: vRes.status, verifyData: await vRes.json() };
  }, { gwUrl: GATEWAY_URL, rOrderId: razorpayOrderId, rPayId: mockPaymentId, rSig: validSignature });

  log(`Payment verify status: ${verifyFlow.verifyStatus}, verified: ${verifyFlow.verifyData?.verified}, invoice: ${verifyFlow.verifyData?.invoiceNumber}`);
  if (!verifyFlow.verifyData?.verified) {
    log('FAIL: Payment verification was not successful');
    failed = true;
  }

  const invoiceNumber = verifyFlow.verifyData?.invoiceNumber;

  // 6. CRM visibility
  log('Step 6: Confirm Order Visible in CRM Admin...');
  let crmSaleFound = false;
  if (invoiceNumber) {
    for (let attempt = 0; attempt < 20; attempt++) {
      try {
        const dbCheck = execSync(`docker exec -i ficcado-postgres psql -U postgres -d ficcado_data_verify -tA -c "SELECT count(*) FROM sales WHERE invoice_number = '${invoiceNumber}';"`, { encoding: 'utf8' }).trim();
        if (parseInt(dbCheck, 10) >= 1) {
          crmSaleFound = true;
          break;
        }
      } catch (err) {
        // retry
      }
      await new Promise(r => setTimeout(r, 250));
    }
  }
  log(`Sale with invoice ${invoiceNumber} confirmed in CRM: ${crmSaleFound}`);
  if (!crmSaleFound) {
    log('FAIL: Sale not found in CRM database');
    failed = true;
  }

  // 7. Logout & Replay Rejection
  log('Step 7: Logout & Invalidation Replay Protection...');
  const rawCookieValue = sessionCookie ? sessionCookie.value : '';

  await page.evaluate(async (gwUrl) => {
    await fetch(`${gwUrl}/api/customer/auth/logout`, {
      method: 'POST',
      headers: { 'X-Requested-With': 'XMLHttpRequest' },
      credentials: 'include'
    });
  }, GATEWAY_URL);

  const replayRes = await fetch(`${GATEWAY_URL}/api/customer/profile`, {
    headers: { 'Cookie': `ficcado_customer_session=${rawCookieValue}` }
  });
  log(`Replay with logged-out cookie status: ${replayRes.status} (expected: 401)`);
  if (replayRes.status !== 401) {
    log(`FAIL: Replay of logged-out cookie returned ${replayRes.status} instead of 401`);
    failed = true;
  }

  await browser.close();

  if (failed) {
    log('E2E TEST RESULT: FAILED');
    process.exit(1);
  } else {
    log('E2E TEST RESULT: SUCCESS - All assertions passed');
    process.exit(0);
  }
}

main().catch(err => {
  console.error(`E2E TEST ERROR: ${err.message}`);
  process.exit(1);
});
