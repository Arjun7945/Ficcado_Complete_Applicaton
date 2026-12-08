import { describe, expect, it } from 'vitest';
import { formatINR, MISSING } from '@/lib/format';
import { invoiceErrorResponse, invoiceRows, invoiceTotals } from '@/lib/invoice';
import { mapSaleResponse } from '@/lib/saleMapper';

const websiteSale = mapSaleResponse({
  id: 41, invoiceNumber: 'FIC-INV-1', saleSource: 'WEBSITE', customerName: 'A', customerPhoneNumber: '9000000000',
  paymentStatus: 'PAID', totalAmount: 1599, paidAmount: 1599, deliveryChargeEnabled: true, deliveryChargeAmount: 99,
  discount: null,
  lineItems: [
    { id: 1, itemName: 'Tee', size: 'M', color: 'Black', quantity: 2, priceEach: 500, totalPrice: 1000 },
    { id: 2, itemName: 'Hoodie', size: 'L', color: null, quantity: 1, priceEach: 500, totalPrice: 500 },
  ],
});

describe('invoice (Phase2-C2)', () => {
  it('prints one row per line item with size and colour', () => {
    const rows = invoiceRows(websiteSale);
    expect(rows.map((r) => [r.name, r.variant, r.quantity, r.lineTotal])).toEqual([
      ['Tee', 'M / Black', 2, 1000],
      ['Hoodie', 'L', 1, 500],
    ]);
  });

  it('totals use the stored grand total; a paid sale owes nothing', () => {
    expect(invoiceTotals(websiteSale)).toEqual({ subtotal: 1500, discount: 0, delivery: 99, grandTotal: 1599, paid: 1599, due: 0 });
  });

  it('an unpaid sale with no discount or delivery has no NaN anywhere', () => {
    const sale = mapSaleResponse({ invoiceNumber: 'FIC-2', paymentStatus: 'NOT_PAID', totalAmount: 700,
      lineItems: [{ id: 3, itemName: 'Cap', size: null, color: null, quantity: 1, priceEach: 700, totalPrice: 700 }] });
    const totals = invoiceTotals(sale);
    expect(totals).toEqual({ subtotal: 700, discount: 0, delivery: 0, grandTotal: 700, paid: 0, due: 700 });
    expect(Object.values(totals).map(formatINR).join(' ')).not.toContain('NaN');
    expect(invoiceRows(sale)[0].variant).toBe(MISSING);
  });

  it('formatINR shows a dash for missing or non-numeric amounts', () => {
    expect(formatINR(null)).toBe(MISSING);
    expect(formatINR('abc')).toBe(MISSING);
    expect(formatINR(1599)).toBe('₹1,599.00');
  });

  it('maps backend errors: unknown invoice is 404 "not found", auth stays 401/403, others are not 404', async () => {
    const notFound = invoiceErrorResponse(Object.assign(new Error('x'), { status: 404 }));
    expect(notFound.status).toBe(404);
    expect(await notFound.json()).toEqual({ error: 'Invoice not found.' });
    expect(invoiceErrorResponse(Object.assign(new Error('x'), { status: 401 })).status).toBe(401);
    expect(invoiceErrorResponse(Object.assign(new Error('x'), { status: 403 })).status).toBe(403);
    expect(invoiceErrorResponse(Object.assign(new Error('x'), { status: 500 })).status).toBe(500);
    expect(invoiceErrorResponse(new Error('network')).status).toBe(502);
  });
});
