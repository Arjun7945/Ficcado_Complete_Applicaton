import { beforeEach, describe, expect, it, vi } from 'vitest';

const patch = vi.fn();
const get = vi.fn();
vi.mock('@/lib/apiClient', () => ({ apiClient: { patch: (...a: unknown[]) => patch(...a), get: (...a: unknown[]) => get(...a) } }));

import { PATCH } from '@/app/api/sales/[id]/delivery/route';

function call(id: string, body: unknown) {
  return PATCH(
    new Request(`http://crm.test/api/sales/${id}/delivery`, { method: 'PATCH', body: JSON.stringify(body) }),
    { params: Promise.resolve({ id }) },
  );
}

describe('PATCH /api/sales/[id]/delivery (Phase2-C4)', () => {
  beforeEach(() => {
    patch.mockReset();
    get.mockReset();
  });

  it('rejects an unknown status or a non-http tracking link before calling the backend', async () => {
    expect((await call('12', { deliveryStatus: 'teleported' })).status).toBe(400);
    expect((await call('12', { deliveryStatus: 'IN_TRANSIT', trackingUrl: 'javascript:alert(1)' })).status).toBe(400);
    expect(patch).not.toHaveBeenCalled();
  });

  it('resolves an invoice number and sends only the delivery fields, blanks as null', async () => {
    get.mockResolvedValue({ id: 12 });
    patch.mockResolvedValue({ id: 12, invoiceNumber: 'FIC-1', deliveryStatus: 'OUT_FOR_DELIVERY', lineItems: [] });

    const res = await call('FIC-1', { deliveryStatus: 'OUT_FOR_DELIVERY', courierName: ' Delhivery ', trackingUrl: '', totalAmount: 1 });

    expect(res.status).toBe(200);
    expect(patch).toHaveBeenCalledWith('/api/sales/12/delivery', {
      deliveryStatus: 'OUT_FOR_DELIVERY', courierName: 'Delhivery', trackingNumber: null, trackingUrl: null,
      expectedDeliveryDate: null, note: null,
    }, expect.anything());
  });

  it('passes the backend 403 through instead of turning it into 500', async () => {
    patch.mockRejectedValue(Object.assign(new Error('Only the delivery details can be changed'), { status: 403 }));
    expect((await call('12', { deliveryStatus: 'IN_TRANSIT' })).status).toBe(403);
  });
});
