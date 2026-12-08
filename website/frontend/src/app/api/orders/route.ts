// =============================================================================
// Orders API Endpoint — /api/orders
// Saves WhatsApp orders in the CRM (invoice number = reference), with bot mitigation,
// rate limiting, zero PII logging, and WhatsApp continue handoff per R4 / D1 / D2 / D3.
// =============================================================================

import { NextRequest } from 'next/server';
import { z } from 'zod';
import { getProducts } from '@/lib/products';
import {
  buildOrderMessage,
  buildWhatsAppUrl,
  CustomerDeliveryDetails,
  VerifiedOrderItem,
} from '@/lib/whatsapp';
import { apiSuccess, apiError } from '@/lib/apiResponse';
import { checkRateLimit, getClientIp } from '@/lib/rateLimit';
import {
  OrderRejectedError,
  OrderServiceUnavailableError,
  saveWhatsAppOrder,
  type SavedWhatsAppOrder,
} from '@/lib/api/whatsappOrders';
import { getColorName } from '@/lib/colors';

export const dynamic = 'force-dynamic';

function cleanIndianMobile(val: unknown): string {
  if (typeof val !== 'string') return '';
  let digits = val.replace(/\D/g, '');
  if (digits.length === 12 && digits.startsWith('91')) {
    digits = digits.slice(2);
  } else if (digits.length === 11 && digits.startsWith('0')) {
    digits = digits.slice(1);
  }
  return digits;
}

function cleanPincode(val: unknown): string {
  if (typeof val !== 'string') return '';
  return val.replace(/\D/g, '').trim();
}

function checkOrigin(req: NextRequest): boolean {
  if (process.env.NODE_ENV !== 'production') return true;
  const origin = req.headers.get('origin');
  const host = req.headers.get('host');
  if (!origin) return true;
  try {
    const originUrl = new URL(origin);
    if (host && originUrl.host === host) return true;
    const siteUrl = process.env.NEXT_PUBLIC_SITE_URL;
    if (siteUrl && originUrl.origin === new URL(siteUrl).origin) return true;
  } catch {}
  return false;
}

const OrderRequestSchema = z.object({
  submission_id: z.string().regex(/^[A-Za-z0-9_-]{16,64}$/, 'Please refresh the page and try again.'),
  customer: z.object({
    fullName: z.string().trim().min(2, 'Name must be at least 2 characters').max(100),
    mobile: z.preprocess(
      cleanIndianMobile,
      z
        .string()
        .regex(/^[6-9]\d{9}$/, 'Please enter a valid 10-digit Indian mobile number')
    ),
    email: z.string().trim().email('Please enter a valid email address').max(120),
  }),
  address: z.object({
    addressLine1: z.string().trim().min(3, 'Address line 1 is too short (min 3 characters)').max(200),
    addressLine2: z.string().trim().max(200).nullish().transform((v) => v || ''),
    city: z.string().trim().min(2, 'City is required (min 2 characters)').max(100),
    state: z.string().trim().min(2, 'State is required (min 2 characters)').max(100),
    pincode: z.preprocess(
      cleanPincode,
      z
        .string()
        .regex(/^[1-9][0-9]{5}$/, 'Please enter a valid 6-digit Indian PIN code')
    ),
    landmark: z.string().trim().max(150).nullish().transform((v) => v || ''),
  }),
  courier_partner_id: z.string().trim().min(1, 'Please select a delivery courier option'),
  items: z
    .array(
      z.object({
        id: z.coerce.number().int().positive(),
        size: z
          .string()
          .trim()
          .nullish()
          .transform((v) => (v && v.trim() !== '' ? v.trim() : 'Free Size')),
        color: z
          .string()
          .trim()
          .nullish()
          .transform((v) => (v && v.trim() !== '' ? v.trim() : 'Standard')),
        qty: z.coerce.number().int().min(1, 'Quantity must be at least 1').max(10, 'Max 10 per item'),
      })
    )
    .min(1, 'Shopping bag cannot be empty')
    .max(20, 'Maximum 20 distinct items per order'),
  // Bot mitigation fields (D3)
  website: z.string().optional(),
  _hp: z.string().optional(),
  form_rendered_at: z.number().optional(),
});

export async function POST(req: NextRequest) {
  const startTime = Date.now();

  try {
    // 1. Origin verification
    if (!checkOrigin(req)) {
      return apiError('FORBIDDEN_ORIGIN', 'Cross-origin request rejected.', { status: 403 });
    }

    // 2. IP Rate limiting (D2: 10 requests per 10 minutes)
    const ip = getClientIp(req);
    const rateCheck = await checkRateLimit(ip, 'orders', 10, 600);
    if (!rateCheck.success) {
      return apiError(
        'RATE_LIMITED',
        'Too many order attempts from your network. Please wait a few minutes before trying again.',
        {
          status: 429,
          headers: {
            'Retry-After': String(rateCheck.resetSeconds),
          },
        }
      );
    }

    const rawBody = await req.json();
    const parseResult = OrderRequestSchema.safeParse(rawBody);

    if (!parseResult.success) {
      const firstIssue = parseResult.error.issues[0];
      const fieldPath = firstIssue?.path?.join('.') || 'order';
      const friendlyError = firstIssue?.message || 'Invalid order information provided.';

      return apiError('VALIDATION_FAILED', friendlyError, {
        status: 400,
        field: fieldPath,
        details: parseResult.error.format(),
      });
    }

    const { submission_id, customer, address, courier_partner_id, items, website, _hp, form_rendered_at } =
      parseResult.data;

    // 3. Honeypot check (D3)
    if (website || _hp) {
      console.warn('[Orders] Bot detected via honeypot.');
      return apiError('BOT_DETECTED', 'Unable to process order.', { status: 400 });
    }

    // 4. Minimum time-to-submit check (D3: min 1.5 seconds)
    if (form_rendered_at && Date.now() - form_rendered_at < 1500) {
      console.warn('[Orders] Bot detected via minimum submit time threshold.');
      return apiError('SUBMISSION_TOO_FAST', 'Please take a moment before placing your order.', { status: 400 });
    }

    // 5. Quantity limit
    const totalQty = items.reduce((sum, i) => sum + i.qty, 0);
    if (totalQty > 50) {
      return apiError('QUANTITY_EXCEEDED', 'Order exceeds maximum quantity limit (50 items).', { status: 400 });
    }

    // 6. Catalog lookup only for item links in the message. Prices, stock and totals come from the CRM.
    const catalog = await getProducts();
    const catalogMap = new Map(catalog.map((p) => [String(p.id), p]));
    for (const item of items) {
      const product = catalogMap.get(String(item.id));
      if (!product) {
        return apiError('ITEM_UNAVAILABLE', `Item with ID "${item.id}" is no longer available in our catalog.`, {
          status: 400,
        });
      }
    }

    // 7. Save the order in the CRM. Its invoice number is the customer's reference.
    const customerAddress = [
      address.addressLine1,
      address.addressLine2,
      address.landmark ? `Landmark: ${address.landmark}` : '',
      `${address.city}, ${address.state} - ${address.pincode}`,
    ]
      .filter(Boolean)
      .join(', ');

    let saved: SavedWhatsAppOrder;
    try {
      saved = await saveWhatsAppOrder({
        submissionId: submission_id,
        customerName: customer.fullName,
        customerPhone: customer.mobile,
        customerEmail: customer.email,
        customerAddress,
        courierId: courier_partner_id,
        lineItems: items.map((i) => ({ itemId: i.id, size: i.size, color: getColorName(i.color), quantity: i.qty })),
      });
    } catch (err) {
      if (err instanceof OrderRejectedError) {
        return apiError('ORDER_REJECTED', err.message, { status: 409 });
      }
      throw err;
    }

    const verifiedItems: VerifiedOrderItem[] = saved.lineItems.map((line) => {
      const product = catalogMap.get(String(line.itemId));
      return {
        id: line.itemId,
        name: line.itemName,
        slug: product?.slug ?? '',
        category: product?.category ?? '',
        size: line.size,
        color: line.color ?? '',
        qty: line.quantity,
        unitPrice: line.unitPrice,
        lineTotal: line.lineTotal,
      };
    });

    const customerDetails: CustomerDeliveryDetails = {
      fullName: customer.fullName,
      mobile: customer.mobile,
      email: customer.email,
      addressLine1: address.addressLine1,
      addressLine2: address.addressLine2,
      city: address.city,
      state: address.state,
      pincode: address.pincode,
      landmark: address.landmark,
    };

    const whatsappMessage = buildOrderMessage({
      referenceId: saved.invoiceNumber,
      customer: customerDetails,
      items: verifiedItems,
      deliveryOptionName: saved.courierName ?? courier_partner_id,
      deliveryCharge: saved.deliveryCharge,
      subtotal: saved.subtotal,
      total: saved.totalAmount,
      date: new Date(),
    });

    const latencyMs = Date.now() - startTime;
    console.info(`[Order API] Order saved: ref=${saved.invoiceNumber} duplicate=${saved.isDuplicate} (${latencyMs}ms)`);

    return apiSuccess(
      {
        referenceId: saved.invoiceNumber,
        whatsappUrl: buildWhatsAppUrl(whatsappMessage),
        subtotal: saved.subtotal,
        deliveryCharge: saved.deliveryCharge,
        total: saved.totalAmount,
        isDuplicate: saved.isDuplicate,
        latencyMs,
      },
      {
        cacheControl: 'no-store, no-cache, must-revalidate',
      }
    );
  } catch (err) {
    if (err instanceof OrderServiceUnavailableError) {
      console.error('[Order API] Order service unavailable:', err.message);
      return apiError('ORDER_SERVICE_UNAVAILABLE', 'Ordering is temporarily unavailable. Please try again shortly.', {
        status: 503,
      });
    }
    console.error('[Order API] Unhandled server error:', (err as Error).message);
    return apiError(
      'ORDER_PROCESSING_FAILED',
      'An unexpected error occurred while placing your order. Please try again.',
      { status: 500 }
    );
  }
}
