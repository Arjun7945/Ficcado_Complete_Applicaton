// Phase 2 D2: /api/orders saves WhatsApp orders in the CRM; the CRM's invoice number is the reference.
import { test, describe, beforeEach, afterEach } from 'node:test';
import assert from 'node:assert/strict';
import {
  saveWhatsAppOrder,
  OrderRejectedError,
  OrderServiceUnavailableError,
} from '../../src/lib/api/whatsappOrders.ts';

const input = {
  submissionId: '3f6c1f2e-6a52-4b8e-9a77-0d6a1c2b9e10',
  customerName: 'Test Customer',
  customerPhone: '9876543210',
  customerEmail: 'test@example.com',
  customerAddress: '12 Test Street, Kochi, Kerala - 682001',
  courierId: 'del-standard',
  lineItems: [{ itemId: 7, size: 'M', color: 'Black', quantity: 2 }],
};

const saved = {
  invoiceNumber: 'FIC-INV-1765180000000-000042',
  isDuplicate: false,
  lineItems: [{ itemId: 7, itemName: 'Tee', size: 'M', color: 'Black', quantity: 2, unitPrice: 500, lineTotal: 1000 }],
  subtotal: 1000,
  deliveryCharge: 0,
  courierName: 'Express Surface Logistics',
  totalAmount: 1000,
};

describe('saveWhatsAppOrder', () => {
  const realFetch = globalThis.fetch;
  let calls;

  beforeEach(() => {
    calls = [];
    process.env.CRM_BACKEND_URL = 'http://crm.test/';
    process.env.INTERNAL_API_KEY = 'test-internal-key';
  });

  afterEach(() => {
    globalThis.fetch = realFetch;
    delete process.env.CRM_BACKEND_URL;
    delete process.env.INTERNAL_API_KEY;
  });

  function respondWith(status, body) {
    globalThis.fetch = async (url, init) => {
      calls.push({ url, init });
      return new Response(JSON.stringify(body), { status, headers: { 'Content-Type': 'application/json' } });
    };
  }

  test('posts to the CRM internal endpoint with the secret and returns the invoice number', async () => {
    respondWith(201, saved);

    const result = await saveWhatsAppOrder(input);

    assert.equal(result.invoiceNumber, saved.invoiceNumber);
    assert.equal(calls[0].url, 'http://crm.test/api/internal/orders/whatsapp-orders');
    assert.equal(calls[0].init.headers['X-Internal-Secret'], 'test-internal-key');
    assert.equal(calls[0].init.cache, 'no-store');
    assert.equal(JSON.parse(calls[0].init.body).submissionId, input.submissionId);
  });

  test('an out-of-stock refusal from the CRM becomes OrderRejectedError with its message', async () => {
    respondWith(422, { detail: 'Tee: Insufficient stock. Available: 1' });

    await assert.rejects(saveWhatsAppOrder(input), (err) => {
      assert.ok(err instanceof OrderRejectedError);
      assert.equal(err.message, 'Tee: Insufficient stock. Available: 1');
      return true;
    });
  });

  test('missing configuration or a CRM failure is reported as unavailable, never as a fake order', async () => {
    delete process.env.INTERNAL_API_KEY;
    await assert.rejects(saveWhatsAppOrder(input), OrderServiceUnavailableError);

    process.env.INTERNAL_API_KEY = 'test-internal-key';
    respondWith(500, { detail: 'boom' });
    await assert.rejects(saveWhatsAppOrder(input), OrderServiceUnavailableError);
  });
});
