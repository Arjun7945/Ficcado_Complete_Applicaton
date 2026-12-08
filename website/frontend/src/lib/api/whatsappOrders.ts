// =============================================================================
// WhatsApp order persistence — /src/lib/api/whatsappOrders.ts
// Server-side only (used by app/api/orders/route.ts). Saves the order in the CRM, which prices it,
// assigns the invoice number and enforces idempotency on submissionId. The gateway blocks
// /api/internal/** from the public, so this calls the CRM backend directly with the internal secret.
// =============================================================================

import { z } from 'zod';

const SavedOrderSchema = z.object({
  invoiceNumber: z.string(),
  isDuplicate: z.boolean(),
  lineItems: z.array(
    z.object({
      itemId: z.number(),
      itemName: z.string(),
      size: z.string(),
      color: z.string().nullable(),
      quantity: z.number(),
      unitPrice: z.number(),
      lineTotal: z.number(),
    })
  ),
  subtotal: z.number(),
  deliveryCharge: z.number(),
  courierName: z.string().nullable(),
  totalAmount: z.number(),
});

export type SavedWhatsAppOrder = z.infer<typeof SavedOrderSchema>;

export interface WhatsAppOrderInput {
  submissionId: string;
  customerName: string;
  customerPhone: string;
  customerEmail: string;
  customerAddress: string;
  courierId: string;
  lineItems: { itemId: number; size: string; color: string; quantity: number }[];
}

/** The CRM refused the order for a reason the customer can act on (out of stock, inactive item). */
export class OrderRejectedError extends Error {}

/** Ordering is not configured or the CRM could not be reached. */
export class OrderServiceUnavailableError extends Error {}

const TIMEOUT_MS = 8000;

export async function saveWhatsAppOrder(input: WhatsAppOrderInput): Promise<SavedWhatsAppOrder> {
  const baseUrl = process.env.CRM_BACKEND_URL?.trim();
  const internalKey = process.env.INTERNAL_API_KEY?.trim();
  if (!baseUrl || !internalKey) {
    throw new OrderServiceUnavailableError('CRM_BACKEND_URL or INTERNAL_API_KEY is not set');
  }

  let res: Response;
  try {
    res = await fetch(`${baseUrl.replace(/\/+$/, '')}/api/internal/orders/whatsapp-orders`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json', 'X-Internal-Secret': internalKey },
      body: JSON.stringify(input),
      cache: 'no-store',
      signal: AbortSignal.timeout(TIMEOUT_MS),
    });
  } catch (err) {
    throw new OrderServiceUnavailableError(`CRM unreachable: ${(err as Error).message}`);
  }

  if (res.status === 422 || res.status === 409) {
    const problem: unknown = await res.json().catch(() => null);
    const parsed = z.object({ detail: z.string() }).safeParse(problem);
    throw new OrderRejectedError(parsed.success ? parsed.data.detail : 'This order could not be placed.');
  }
  if (!res.ok) {
    throw new OrderServiceUnavailableError(`CRM answered ${res.status}`);
  }

  return SavedOrderSchema.parse(await res.json());
}
