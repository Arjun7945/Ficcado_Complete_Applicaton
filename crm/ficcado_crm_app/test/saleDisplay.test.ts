import { describe, expect, it } from 'vitest';
import { displayText, MISSING } from '@/lib/format';
import { mapSaleResponse } from '@/lib/saleMapper';

describe('displayText', () => {
  it('shows a dash for missing values and never "null" or "undefined"', () => {
    expect(displayText(null)).toBe(MISSING);
    expect(displayText(undefined)).toBe(MISSING);
    expect(displayText('   ')).toBe(MISSING);
    expect(displayText('UPI')).toBe('UPI');
  });
});

describe('mapSaleResponse (Phase2-F5)', () => {
  it('keeps missing optional fields as null instead of placeholder strings', () => {
    const sale = mapSaleResponse({
      invoiceNumber: 'FIC-1', customerName: 'A', customerPhoneNumber: '9000000000',
      customerEmail: null, customerAddress: null, transactionId: null, modeOfPayment: null, receivedBy: null,
      lineItems: [],
    });
    expect(sale.customerEmail).toBeNull();
    expect(sale.customerAddress).toBeNull();
    expect(sale.transactionId).toBeNull();
    expect(sale.modeOfPayment).toBeNull();
    expect(sale.receivedBy).toBeNull();
  });
});

describe('mapSaleResponse (Phase2-C1)', () => {
  it('passes through the sale source and the payment and tracking fields', () => {
    const sale = mapSaleResponse({
      invoiceNumber: 'FIC-2', saleSource: 'WEBSITE', razorpayOrderId: 'order_1', paidAmount: 1549,
      paidAt: '2026-12-08T06:30:00Z', courierName: 'Express', trackingNumber: null, lineItems: [], remarks: null,
    });
    expect(sale.saleSource).toBe('WEBSITE');
    expect(sale.razorpayOrderId).toBe('order_1');
    expect(sale.paidAmount).toBe(1549);
    expect(sale.paidAt).toBe('2026-12-08T06:30:00Z');
    expect(sale.courierName).toBe('Express');
    expect(sale.trackingNumber).toBeNull();
    expect(sale.remarks).toBeNull();
  });
});
