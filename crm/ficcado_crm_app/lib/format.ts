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

const INR = new Intl.NumberFormat('en-IN', { style: 'currency', currency: 'INR', minimumFractionDigits: 2 });

/** Rupee amounts for display. Missing or non-numeric values show the dash, never "NaN". */
export function formatINR(value: string | number | null | undefined): string {
  if (value === null || value === undefined || String(value).trim() === '') return MISSING;
  const amount = Number(value);
  return Number.isFinite(amount) ? INR.format(amount) : MISSING;
}
