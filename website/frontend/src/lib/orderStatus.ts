// =============================================================================
// Order status labels — /src/lib/orderStatus.ts (Phase 2 W3)
// The one place that turns the CRM's internal status codes into what a customer reads.
// =============================================================================

export type StatusTone = 'progress' | 'success' | 'danger';

export interface StatusLabel {
  label: string;
  tone: StatusTone;
}

const DELIVERY: Record<string, StatusLabel> = {
  PENDING: { label: 'Order placed', tone: 'progress' },
  CONFIRMED: { label: 'Confirmed', tone: 'progress' },
  PACKED_AND_READY_FOR_SHIPMENT: { label: 'Packed', tone: 'progress' },
  IN_TRANSIT: { label: 'Shipped', tone: 'progress' },
  OUT_FOR_DELIVERY: { label: 'Out for delivery', tone: 'progress' },
  DELIVERED: { label: 'Delivered', tone: 'success' },
  ORDER_DELIVERED_SUCCESSFULLY: { label: 'Delivered', tone: 'success' },
  CANCELLED: { label: 'Cancelled', tone: 'danger' },
  FAILED: { label: 'Delivery failed', tone: 'danger' },
  ORDER_MISSING: { label: "Delivery issue, we're looking into it", tone: 'danger' },
  ORDER_FAILED_TO_DELIVER_AND_RETURNING_BACK: { label: 'Delivery failed, returning to us', tone: 'danger' },
  SPECIFIC_ITEMS_RETURNING: { label: 'Some items being returned', tone: 'progress' },
  ALL_ITEMS_RETURNING_BACK: { label: 'Return in progress', tone: 'progress' },
  RETURNED: { label: 'Returned', tone: 'danger' },
};

const PAYMENT: Record<string, StatusLabel> = {
  PAID: { label: 'Paid', tone: 'success' },
  PARTIALLY_PAID: { label: 'Partly paid', tone: 'progress' },
  CREDIT: { label: 'Payment due', tone: 'progress' },
  UNPAID: { label: 'Not paid', tone: 'danger' },
  NOT_PAID: { label: 'Not paid', tone: 'danger' },
};

/** The happy path shown as a progress bar; other statuses are shown on their own. */
export const DELIVERY_STEPS = ['Order placed', 'Confirmed', 'Packed', 'Shipped', 'Out for delivery', 'Delivered'] as const;

/** A status the CRM adds later still reads sensibly ("NEW_STATUS" → "New status") instead of breaking the page. */
function readable(code: string): StatusLabel {
  const words = code.toLowerCase().split('_').filter(Boolean).join(' ');
  return { label: words ? words[0].toUpperCase() + words.slice(1) : 'Status unavailable', tone: 'progress' };
}

export function deliveryStatusLabel(code: string): StatusLabel {
  return DELIVERY[code] ?? readable(code);
}

export function paymentStatusLabel(code: string): StatusLabel {
  return PAYMENT[code] ?? readable(code);
}

/** Index in DELIVERY_STEPS reached by this status, or -1 when it isn't on the happy path. */
export function deliveryStepIndex(code: string): number {
  return (DELIVERY_STEPS as readonly string[]).indexOf(deliveryStatusLabel(code).label);
}

/** Only http(s) tracking links are rendered as links. */
export function trackingHref(url: string | null | undefined): string | null {
  if (!url) return null;
  try {
    const parsed = new URL(url);
    return parsed.protocol === 'https:' || parsed.protocol === 'http:' ? parsed.href : null;
  } catch {
    return null;
  }
}

/** "2026-12-12" (a calendar date, no time zone) → "12 Dec 2026". */
export function formatCalendarDate(isoDate: string): string {
  const [year, month, day] = isoDate.split('-').map(Number);
  return new Intl.DateTimeFormat('en-IN', { day: 'numeric', month: 'short', year: 'numeric', timeZone: 'UTC' })
    .format(new Date(Date.UTC(year, month - 1, day)));
}
