/**
 * lib/salesListQuery.ts
 * The sales list's tab, filters, search, sort and page (C3/C5), kept in the URL so a refresh or a shared
 * link shows the same view. The page reads it from the URL; the /api/sales/list proxy reads the same
 * params and forwards them to the backend, which does all filtering, searching and sorting.
 */
import { z } from 'zod';
import { DeliveryStatus, PaymentStatus, SaleSource, SaleStatus } from '@/lib/enums';

export const SALES_PAGE_SIZE = 25;

const isoDate = z.iso.date();

const SalesListQuerySchema = z.object({
  source: z.enum(SaleSource).nullable().catch(null),
  q: z.string().trim().max(100).catch(''),
  paymentStatus: z.enum(PaymentStatus).nullable().catch(null),
  saleStatus: z.enum(SaleStatus).nullable().catch(null),
  deliveryStatus: z.enum(DeliveryStatus).nullable().catch(null),
  from: isoDate.nullable().catch(null),
  to: isoDate.nullable().catch(null),
  sort: z.enum(['createdAt', 'totalAmount']).catch('createdAt'),
  direction: z.enum(['asc', 'desc']).catch('desc'),
  page: z.coerce.number().int().min(0).catch(0),
});

export type SalesListQuery = z.infer<typeof SalesListQuerySchema>;

export const DEFAULT_SALES_LIST_QUERY: SalesListQuery = SalesListQuerySchema.parse({});

/** Unknown or malformed values fall back to their defaults instead of breaking the page. */
export function parseSalesListQuery(params: URLSearchParams): SalesListQuery {
  const get = (key: string) => params.get(key) ?? undefined;
  return SalesListQuerySchema.parse({
    source: get('source') ?? null,
    q: get('q') ?? '',
    paymentStatus: get('paymentStatus') ?? null,
    saleStatus: get('saleStatus') ?? null,
    deliveryStatus: get('deliveryStatus') ?? null,
    from: get('from') ?? null,
    to: get('to') ?? null,
    sort: get('sort'),
    direction: get('direction'),
    page: get('page'),
  });
}

/** URL params for the page: only values that differ from the defaults. */
export function toUrlParams(query: SalesListQuery): URLSearchParams {
  const params = new URLSearchParams();
  for (const [key, value] of Object.entries(query)) {
    const fallback = DEFAULT_SALES_LIST_QUERY[key as keyof SalesListQuery];
    if (value !== null && value !== '' && value !== fallback) params.set(key, String(value));
  }
  return params;
}

/** Params for GET /api/sales/page on the backend. */
export function toBackendPageParams(query: SalesListQuery): URLSearchParams {
  const params = toUrlParams(query);
  params.set('sort', query.sort);
  params.set('direction', query.direction);
  params.set('page', String(query.page));
  params.set('size', String(SALES_PAGE_SIZE));
  return params;
}

/** Params for GET /api/sales/counts: the same filters without source, sort or page. */
export function toBackendCountParams(query: SalesListQuery): URLSearchParams {
  const params = toUrlParams({ ...query, source: null, sort: 'createdAt', direction: 'desc', page: 0 });
  return params;
}
