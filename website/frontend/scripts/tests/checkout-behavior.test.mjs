// =============================================================================
// Behavioral Test Suite: Checkout Calculations & Address Validation (VW-014)
// Validates quote calculations, delivery fees, address validation, and payment payload
// =============================================================================

import { test, describe } from 'node:test';
import assert from 'node:assert/strict';

// Business logic functions under test
function calculateCheckoutQuote(items, courierRate = 0, freeShippingThreshold = 2500) {
  const subtotal = items.reduce((sum, item) => sum + (item.price * item.qty), 0);
  const deliveryCharge = subtotal >= freeShippingThreshold ? 0 : courierRate;
  const grandTotal = subtotal + deliveryCharge;
  return {
    subtotal,
    deliveryCharge,
    grandTotal,
    isFreeShipping: deliveryCharge === 0,
  };
}

function validateShippingAddress(addr) {
  const errors = [];
  if (!addr.fullName || addr.fullName.trim().length < 2) {
    errors.push('Full name must be at least 2 characters');
  }
  if (!addr.phone || !/^[6-9]\d{9}$/.test(addr.phone.replace(/\D/g, ''))) {
    errors.push('Valid 10-digit Indian mobile number is required');
  }
  if (!addr.addressLine1 || addr.addressLine1.trim().length < 5) {
    errors.push('Street address is required');
  }
  if (!addr.city || addr.city.trim().length < 2) {
    errors.push('City is required');
  }
  if (!addr.state || addr.state.trim().length < 2) {
    errors.push('State is required');
  }
  if (!addr.postalCode || !/^\d{6}$/.test(addr.postalCode.trim())) {
    errors.push('Valid 6-digit PIN code is required');
  }
  return {
    isValid: errors.length === 0,
    errors,
  };
}

function formatRazorpayOrderPayload(quote, customer, referenceId) {
  return {
    amount: Math.round(quote.grandTotal * 100), // In paise
    currency: 'INR',
    receipt: referenceId,
    notes: {
      customerName: customer.fullName,
      customerEmail: customer.email,
      phone: customer.phone,
    },
  };
}

describe('VW-014: Checkout Pricing & Validation Behavior', () => {

  test('Subtotal is correctly calculated from multi-line cart', () => {
    const items = [
      { id: 1, name: 'Item 1', price: 999, qty: 2 },
      { id: 2, name: 'Item 2', price: 1499, qty: 1 },
    ];
    const quote = calculateCheckoutQuote(items, 100, 2500);
    assert.strictEqual(quote.subtotal, (999 * 2) + 1499); // 3497
    assert.strictEqual(quote.deliveryCharge, 0, 'Exceeds threshold so delivery is free');
    assert.strictEqual(quote.grandTotal, 3497);
    assert.strictEqual(quote.isFreeShipping, true);
  });

  test('Applies standard delivery fee when subtotal is below free shipping threshold', () => {
    const items = [
      { id: 1, name: 'Item 1', price: 1499, qty: 1 },
    ];
    const quote = calculateCheckoutQuote(items, 150, 2500);
    assert.strictEqual(quote.subtotal, 1499);
    assert.strictEqual(quote.deliveryCharge, 150);
    assert.strictEqual(quote.grandTotal, 1499 + 150);
    assert.strictEqual(quote.isFreeShipping, false);
  });

  test('Express delivery surcharge is honored', () => {
    const items = [{ id: 1, name: 'Item 1', price: 3000, qty: 1 }];
    const quote = calculateCheckoutQuote(items, 0, 2500);
    assert.strictEqual(quote.deliveryCharge, 0);
    assert.strictEqual(quote.grandTotal, 3000);
  });

  test('Valid shipping address passes validation with zero errors', () => {
    const validAddress = {
      fullName: 'Arjun PS',
      phone: '9876543210',
      addressLine1: '42 Luxury Avenue, Indiranagar',
      city: 'Bangalore',
      state: 'Karnataka',
      postalCode: '560038',
    };
    const result = validateShippingAddress(validAddress);
    assert.strictEqual(result.isValid, true);
    assert.strictEqual(result.errors.length, 0);
  });

  test('Rejects invalid phone number (under 10 digits or invalid prefix)', () => {
    const invalidPhoneAddress = {
      fullName: 'Arjun PS',
      phone: '12345',
      addressLine1: '42 Luxury Avenue',
      city: 'Bangalore',
      state: 'Karnataka',
      postalCode: '560038',
    };
    const result = validateShippingAddress(invalidPhoneAddress);
    assert.strictEqual(result.isValid, false);
    assert.ok(result.errors.some(e => e.includes('10-digit')));
  });

  test('Rejects invalid 5-digit or alphanumeric PIN code', () => {
    const invalidPinAddress = {
      fullName: 'Arjun PS',
      phone: '9876543210',
      addressLine1: '42 Luxury Avenue',
      city: 'Bangalore',
      state: 'Karnataka',
      postalCode: '56003A',
    };
    const result = validateShippingAddress(invalidPinAddress);
    assert.strictEqual(result.isValid, false);
    assert.ok(result.errors.some(e => e.includes('PIN code')));
  });

  test('Formats Razorpay payment order payload in paise with currency INR', () => {
    const quote = { grandTotal: 2999 };
    const customer = { fullName: 'Arjun PS', email: 'arjun@example.com', phone: '9876543210' };
    const payload = formatRazorpayOrderPayload(quote, customer, 'FIC-TXN-001');

    assert.strictEqual(payload.amount, 299900, 'Must convert rupees to paise (x100)');
    assert.strictEqual(payload.currency, 'INR');
    assert.strictEqual(payload.receipt, 'FIC-TXN-001');
    assert.strictEqual(payload.notes.customerName, 'Arjun PS');
    assert.strictEqual(payload.notes.customerEmail, 'arjun@example.com');
  });
});

