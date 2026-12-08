/**
 * lib/invoice.ts
 * Turns a mapped sale (lib/saleMapper.ts) into the rows and totals printed on an invoice.
 * The grand total is the sale's stored total: this module only lays it out, it never re-prices.
 */
import { PaymentStatus } from '@/lib/enums';

export interface InvoiceLineItem {
  id?: number | null;
  itemName?: string | null;
  size?: string | null;
  color?: string | null;
  quantity?: number | null;
  priceEach?: number | string | null;
  totalPrice?: number | string | null;
}

export interface InvoiceSale {
  lineItems: InvoiceLineItem[];
  discount?: number | null;
  deliveryChargeToggle?: boolean;
  deliveryChargeAmount?: number | null;
  totalAmount: string | number;
  paymentStatus?: string | null;
  paidAmount?: number | string | null;
}

export interface InvoiceRow {
  key: string;
  name: string;
  variant: string;
  quantity: number;
  unitPrice: number;
  lineTotal: number;
}

export interface InvoiceTotals {
  subtotal: number;
  discount: number;
  delivery: number;
  grandTotal: number;
  paid: number;
  due: number;
}

function toAmount(value: number | string | null | undefined): number {
  const n = Number(value);
  return Number.isFinite(n) ? n : 0;
}

export function invoiceRows(sale: InvoiceSale): InvoiceRow[] {
  return sale.lineItems.map((li, index) => {
    const quantity = toAmount(li.quantity) || 1;
    const unitPrice = toAmount(li.priceEach);
    return {
      // Saved line items always have an id; the index only covers unsaved previews.
      key: li.id != null ? String(li.id) : `line-${index}`,
      name: li.itemName?.trim() || '—',
      variant: [li.size, li.color].map((v) => v?.trim()).filter(Boolean).join(' / ') || '—',
      quantity,
      unitPrice,
      lineTotal: li.totalPrice != null ? toAmount(li.totalPrice) : unitPrice * quantity,
    };
  });
}

export function invoiceTotals(sale: InvoiceSale): InvoiceTotals {
  const subtotal = invoiceRows(sale).reduce((sum, row) => sum + row.lineTotal, 0);
  const grandTotal = toAmount(sale.totalAmount);
  const recordedPaid = sale.paidAmount != null ? toAmount(sale.paidAmount) : null;
  const paid = sale.paymentStatus === PaymentStatus.PAID ? (recordedPaid ?? grandTotal) : (recordedPaid ?? 0);
  return {
    subtotal,
    discount: toAmount(sale.discount),
    delivery: sale.deliveryChargeToggle ? toAmount(sale.deliveryChargeAmount) : 0,
    grandTotal,
    paid,
    due: Math.max(0, grandTotal - paid),
  };
}

/** Keeps the backend's status: 404 is only "no such invoice"; 401/403 stay access errors. */
export function invoiceErrorResponse(err: unknown): Response {
  const status = typeof err === 'object' && err !== null && 'status' in err && typeof err.status === 'number'
    ? err.status
    : 502;
  if (status === 404) return Response.json({ error: 'Invoice not found.' }, { status: 404 });
  if (status === 401) return Response.json({ error: 'Please sign in again.' }, { status: 401 });
  if (status === 403) return Response.json({ error: 'You do not have access to this invoice.' }, { status: 403 });
  return Response.json({ error: "Couldn't load this invoice. Please try again." }, { status: status >= 500 ? status : 502 });
}
