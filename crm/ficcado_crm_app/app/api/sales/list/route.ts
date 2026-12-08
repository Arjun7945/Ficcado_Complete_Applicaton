import { apiClient } from '@/lib/apiClient';
import { mapSaleResponse } from '@/lib/saleMapper';
import { parseSalesListQuery, toBackendCountParams, toBackendPageParams } from '@/lib/salesListQuery';

export const dynamic = 'force-dynamic';

interface BackendPage {
  content: unknown[];
  totalElements: number;
  page: number;
  size: number;
  totalPages: number;
}

/** GET /api/sales/list: one page of the sales list plus the per-tab counts, both filtered on the backend. */
export async function GET(request: Request) {
  const query = parseSalesListQuery(new URL(request.url).searchParams);
  const options = { headers: { cookie: request.headers.get('cookie') || '' } };
  try {
    const [page, counts] = await Promise.all([
      apiClient.get<BackendPage>(`/api/sales/page?${toBackendPageParams(query)}`, options),
      apiClient.get<Record<string, number>>(`/api/sales/counts?${toBackendCountParams(query)}`, options),
    ]);
    return Response.json({ ...page, content: page.content.map(mapSaleResponse), counts });
  } catch (err: unknown) {
    const status = typeof err === 'object' && err !== null && 'status' in err && typeof err.status === 'number' ? err.status : 502;
    const message = err instanceof Error ? err.message : "Couldn't load sales.";
    return Response.json({ error: message }, { status });
  }
}
