import { z } from 'zod';
import { apiClient } from '@/lib/apiClient';
import { DeliveryStatus } from '@/lib/enums';
import { mapSaleResponse } from '@/lib/saleMapper';

export const dynamic = 'force-dynamic';

const optionalText = (max: number) => z.string().trim().max(max).nullish().transform((v) => v || null);

const DeliveryUpdateSchema = z.object({
  deliveryStatus: z.enum(DeliveryStatus),
  courierName: optionalText(100),
  trackingNumber: optionalText(100),
  trackingUrl: z.union([z.literal(''), z.url({ protocol: /^https?$/ })]).nullish().transform((v) => v || null),
  expectedDeliveryDate: z.union([z.literal(''), z.iso.date()]).nullish().transform((v) => v || null),
  note: optionalText(500),
});

function statusOf(err: unknown): number {
  return typeof err === 'object' && err !== null && 'status' in err && typeof err.status === 'number' ? err.status : 502;
}

/** PATCH /api/sales/{id or invoice}/delivery: the only edit allowed on website, WhatsApp and custom sales. */
export async function PATCH(request: Request, props: { params: Promise<{ id: string }> }) {
  const params = await props.params;
  const parsed = DeliveryUpdateSchema.safeParse(await request.json().catch(() => null));
  if (!parsed.success) {
    return Response.json({ error: parsed.error.issues[0]?.message ?? 'Invalid delivery details.' }, { status: 400 });
  }

  const cookieHeader = request.headers.get('cookie') || '';
  try {
    let numericId = params.id;
    if (!/^\d+$/.test(params.id)) {
      const existing = await apiClient.get<{ id: number }>(`/api/sales/by-invoice/${encodeURIComponent(params.id)}`, {
        headers: { cookie: cookieHeader },
      });
      numericId = String(existing.id);
    }
    const updated = await apiClient.patch(`/api/sales/${numericId}/delivery`, parsed.data, {
      headers: { cookie: cookieHeader },
    });
    return Response.json({ success: true, sale: mapSaleResponse(updated) });
  } catch (err: unknown) {
    const message = err instanceof Error ? err.message : "Couldn't update delivery.";
    return Response.json({ error: message }, { status: statusOf(err) });
  }
}
