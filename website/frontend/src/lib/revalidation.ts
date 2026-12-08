// =============================================================================
// Revalidation request checks — /src/lib/revalidation.ts (Phase 2 W2 / D6)
// Decides whether a POST /api/revalidate call is allowed and which tags it may expire.
// =============================================================================

import { createHash, timingSafeEqual } from 'node:crypto';
import { z } from 'zod';
import { REVALIDATABLE_TAG } from '@/lib/catalogTags';

export const REVALIDATE_SECRET_HEADER = 'x-revalidate-secret';
export const MIN_REVALIDATE_SECRET_BYTES = 32;

const RevalidateBody = z.object({
  tags: z.array(z.string().regex(REVALIDATABLE_TAG)).min(1).max(50),
});

export type RevalidationDecision =
  | { ok: true; tags: string[] }
  | { ok: false; status: 400 | 401 | 503; code: string; message: string };

/** Hashing first gives equal-length buffers, so the comparison takes the same time for any input. */
function secretMatches(given: string, expected: string): boolean {
  const digest = (value: string) => createHash('sha256').update(value).digest();
  return timingSafeEqual(digest(given), digest(expected));
}

export function checkRevalidationRequest(
  givenSecret: string | null,
  expectedSecret: string | undefined,
  body: unknown,
): RevalidationDecision {
  const expected = expectedSecret ?? '';
  if (Buffer.byteLength(expected) < MIN_REVALIDATE_SECRET_BYTES) {
    return { ok: false, status: 503, code: 'REVALIDATION_DISABLED', message: 'Revalidation is not configured on this storefront.' };
  }
  if (!secretMatches(givenSecret ?? '', expected)) {
    return { ok: false, status: 401, code: 'UNAUTHORIZED', message: 'Invalid revalidation secret.' };
  }
  const parsed = RevalidateBody.safeParse(body);
  if (!parsed.success) {
    return { ok: false, status: 400, code: 'INVALID_TAGS', message: 'Body must be {"tags": [...]} with known catalog tags only.' };
  }
  return { ok: true, tags: [...new Set(parsed.data.tags)] };
}
