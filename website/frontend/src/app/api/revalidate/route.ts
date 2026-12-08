// =============================================================================
// On-demand catalog revalidation — POST /api/revalidate (Phase 2 W2 / D6)
// Called by the CRM backend after a committed catalog change. Expires the given cache tags so the
// next request for an affected page or fetch loads fresh data.
// =============================================================================

import { revalidateTag } from 'next/cache';
import { NextRequest } from 'next/server';
import { apiError, apiSuccess } from '@/lib/apiResponse';
import { checkRateLimit, getClientIp } from '@/lib/rateLimit';
import { REVALIDATE_SECRET_HEADER, checkRevalidationRequest } from '@/lib/revalidation';

export const dynamic = 'force-dynamic';

export async function POST(req: NextRequest) {
  const rate = await checkRateLimit(getClientIp(req), 'revalidate', 120, 60);
  if (!rate.success) {
    return apiError('RATE_LIMITED', 'Too many revalidation requests.', {
      status: 429,
      headers: { 'Retry-After': String(rate.resetSeconds) },
    });
  }

  const decision = checkRevalidationRequest(
    req.headers.get(REVALIDATE_SECRET_HEADER),
    process.env.STOREFRONT_REVALIDATE_SECRET,
    await req.json().catch(() => null),
  );
  if (!decision.ok) {
    return apiError(decision.code, decision.message, { status: decision.status });
  }

  // expire 0: the next request fetches fresh data instead of being served the stale copy once more,
  // so a deleted or hidden product disappears on the very next page view.
  for (const tag of decision.tags) {
    revalidateTag(tag, { expire: 0 });
  }
  return apiSuccess({ revalidated: decision.tags });
}
