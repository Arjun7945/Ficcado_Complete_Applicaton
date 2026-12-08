import { describe, expect, it, vi } from 'vitest';

const get = vi.fn(async (endpoint: string) => {
  if (endpoint.startsWith('/api/sales/counts')) return { ALL: 4, ADMIN: 1, WEBSITE: 1, WHATSAPP: 1, CUSTOM: 1 };
  return {
    content: [{ id: 9, invoiceNumber: 'FIC-9', saleSource: 'WEBSITE', paymentStatus: 'PAID', totalAmount: 250, lineItems: [] }],
    totalElements: 1, page: 0, size: 25, totalPages: 1,
  };
});
vi.mock('@/lib/apiClient', () => ({ apiClient: { get: (endpoint: string) => get(endpoint) } }));

import { GET } from '@/app/api/sales/list/route';
import {
  DEFAULT_SALES_LIST_QUERY,
  parseSalesListQuery,
  toBackendCountParams,
  toBackendPageParams,
  toUrlParams,
} from '@/lib/salesListQuery';

describe('sales list URL state (Phase2-C3/C5)', () => {
  it('defaults to All, newest first, page 1', () => {
    expect(parseSalesListQuery(new URLSearchParams())).toEqual(DEFAULT_SALES_LIST_QUERY);
    expect(DEFAULT_SALES_LIST_QUERY).toMatchObject({ source: null, sort: 'createdAt', direction: 'desc', page: 0 });
  });

  it('keeps the tab and filters through a refresh (URL → query → URL)', () => {
    const url = 'source=WHATSAPP&q=FIC-1&paymentStatus=PAID&deliveryStatus=IN_TRANSIT&from=2026-12-01&to=2026-12-08&sort=totalAmount&direction=asc&page=2';
    expect(toUrlParams(parseSalesListQuery(new URLSearchParams(url))).toString()).toBe(url);
  });

  it('ignores unknown or malformed values instead of breaking the page', () => {
    const query = parseSalesListQuery(new URLSearchParams('source=EMAIL&paymentStatus=Paid&from=yesterday&sort=name&page=-3'));
    expect(query).toEqual(DEFAULT_SALES_LIST_QUERY);
  });

  it('sends the page size and sort to the backend, and counts without source or paging', () => {
    const query = parseSalesListQuery(new URLSearchParams('source=ADMIN&q=ravi&page=1'));
    expect(Object.fromEntries(toBackendPageParams(query))).toEqual({
      source: 'ADMIN', q: 'ravi', page: '1', size: '25', sort: 'createdAt', direction: 'desc',
    });
    expect(Object.fromEntries(toBackendCountParams(query))).toEqual({ q: 'ravi' });
  });
});

describe('GET /api/sales/list', () => {
  it('returns one page plus the tab counts from the backend, filtered the same way', async () => {
    const res = await GET(new Request('http://crm.test/api/sales/list?source=WEBSITE&q=%20ravi%20'));
    const body = await res.json();

    expect(get).toHaveBeenCalledWith('/api/sales/page?source=WEBSITE&q=ravi&sort=createdAt&direction=desc&page=0&size=25');
    expect(get).toHaveBeenCalledWith('/api/sales/counts?q=ravi');
    expect(body.counts.ALL).toBe(4);
    expect(body.content[0]).toMatchObject({ invoiceNumber: 'FIC-9', saleSource: 'WEBSITE', totalAmount: '250' });
  });

  it('passes a backend error status through', async () => {
    get.mockRejectedValueOnce(Object.assign(new Error('Forbidden'), { status: 403 }));
    const res = await GET(new Request('http://crm.test/api/sales/list'));
    expect(res.status).toBe(403);
  });
});
