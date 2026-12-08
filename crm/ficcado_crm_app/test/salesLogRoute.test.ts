import { describe, expect, it, vi } from 'vitest';

vi.mock('@/lib/apiClient', () => ({
  apiClient: {
    get: vi.fn(async () => [
      { id: 7, invoiceNumber: 'FIC-1', operation: 'CREATE', createdAt: '2026-12-08T06:00:00Z' },
      { id: 8, invoiceNumber: 'FIC-1', operation: 'UPDATE', createdAt: '2026-12-08T06:00:00Z' },
    ]),
  },
}));

import { GET } from '@/app/api/sales-log/route';

describe('GET /api/sales-log (Phase2-C6)', () => {
  it('gives every log row a unique sno taken from its id, so React keys never repeat', async () => {
    const res = await GET(new Request('http://crm.test/api/sales-log'));
    const { logs } = (await res.json()) as { logs: { sno: string }[] };
    expect(logs.map((l) => l.sno)).toEqual(['7', '8']);
  });
});
