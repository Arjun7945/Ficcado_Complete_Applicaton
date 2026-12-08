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
