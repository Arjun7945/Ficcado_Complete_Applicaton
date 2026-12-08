// =============================================================================
// Phase 2 W3: customers read plain status labels, never internal CRM codes.
// =============================================================================

import { test, describe } from 'node:test';
import assert from 'node:assert/strict';
import {
  DELIVERY_STEPS,
  deliveryStatusLabel,
  deliveryStepIndex,
  formatCalendarDate,
  paymentStatusLabel,
  trackingHref,
} from '../../src/lib/orderStatus.ts';

const CRM_DELIVERY_STATUSES = [
  'CONFIRMED', 'PACKED_AND_READY_FOR_SHIPMENT', 'IN_TRANSIT', 'OUT_FOR_DELIVERY', 'ORDER_DELIVERED_SUCCESSFULLY',
  'ORDER_MISSING', 'ORDER_FAILED_TO_DELIVER_AND_RETURNING_BACK', 'SPECIFIC_ITEMS_RETURNING', 'ALL_ITEMS_RETURNING_BACK',
  'DELIVERED', 'PENDING', 'FAILED', 'RETURNED', 'CANCELLED',
];

describe('order status labels', () => {
  test('the happy path reads as the customer expects, in order', () => {
    const path = ['PENDING', 'CONFIRMED', 'PACKED_AND_READY_FOR_SHIPMENT', 'IN_TRANSIT', 'OUT_FOR_DELIVERY', 'DELIVERED'];
    assert.deepEqual(path.map((s) => deliveryStatusLabel(s).label), [...DELIVERY_STEPS]);
    assert.deepEqual(path.map(deliveryStepIndex), [0, 1, 2, 3, 4, 5]);
  });

  test('every CRM delivery status has a written label (no raw codes shown)', () => {
    for (const code of CRM_DELIVERY_STATUSES) {
      const { label } = deliveryStatusLabel(code);
      assert.ok(!label.includes('_') && label !== code, `${code} → ${label}`);
    }
  });

  test('cancelled and returned are off the progress bar and shown as problems', () => {
    for (const code of ['CANCELLED', 'RETURNED', 'FAILED']) {
      assert.equal(deliveryStepIndex(code), -1);
      assert.equal(deliveryStatusLabel(code).tone, 'danger');
    }
    assert.equal(deliveryStatusLabel('ORDER_DELIVERED_SUCCESSFULLY').tone, 'success');
  });

  test('payment labels; both unpaid codes read the same', () => {
    assert.equal(paymentStatusLabel('PAID').label, 'Paid');
    assert.equal(paymentStatusLabel('UNPAID').label, paymentStatusLabel('NOT_PAID').label);
  });

  test('a status added to the CRM later still reads sensibly', () => {
    assert.deepEqual(deliveryStatusLabel('HELD_AT_HUB'), { label: 'Held at hub', tone: 'progress' });
  });
});

describe('tracking display helpers', () => {
  test('only http(s) tracking links become links', () => {
    assert.equal(trackingHref('https://track.example/DL123'), 'https://track.example/DL123');
    assert.equal(trackingHref('javascript:alert(1)'), null);
    assert.equal(trackingHref('not a url'), null);
    assert.equal(trackingHref(null), null);
  });

  test('an expected delivery date shows the same calendar day in any time zone', () => {
    assert.equal(formatCalendarDate('2026-12-12'), '12 Dec 2026');
  });
});
