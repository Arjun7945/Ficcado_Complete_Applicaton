/**
 * lib/format.ts
 * Display formatting for optional values. The backend stores missing data as NULL;
 * this is the one place that decides how "missing" looks on screen.
 */

export const MISSING = '—';

export function displayText(value: string | number | null | undefined): string {
  if (value === null || value === undefined) return MISSING;
  const text = String(value).trim();
  return text === '' ? MISSING : text;
}
