'use client';

/**
 * app/(app)/dashboard/sales/page.tsx
 *
 * Sales list (Phase 2 C3/C5): source tabs with counts, filters, search, sort and pagination.
 * The backend does all filtering, searching, sorting and paging; the view lives in the URL
 * (lib/salesListQuery.ts) so a refresh or a shared link shows the same tab and filters.
 */

import React, { Suspense, useEffect, useState } from 'react';
import Link from 'next/link';
import { usePathname, useRouter, useSearchParams } from 'next/navigation';
import LoadingGecko from '@/components/LoadingGecko';
import ErrorMessage from '@/components/ErrorMessage';
import MobileBackButton from '@/components/MobileBackButton';
import StatusBadge from '@/components/StatusBadge';
import { formatISTDateTime } from '@/lib/dateUtils';
import { formatINR } from '@/lib/format';
import { logger } from '@/lib/logger';
import {
  DELIVERY_STATUS_LABELS,
  DELIVERY_STATUS_OPTIONS,
  PAYMENT_STATUS_LABELS,
  PAYMENT_STATUS_OPTIONS,
  SALE_SOURCE_LABELS,
  SALE_STATUS_LABELS,
  SALE_STATUS_OPTIONS,
  SaleSource,
  type DeliveryStatus,
  type PaymentStatus,
  type SaleStatus,
} from '@/lib/enums';
import { parseSalesListQuery, toUrlParams, type SalesListQuery } from '@/lib/salesListQuery';

interface SaleRow {
  id: number;
  invoiceNumber: string;
  saleSource: SaleSource | null;
  saleStatus: string;
  paymentStatus: string;
  deliveryStatus: string;
  customerName: string;
  customerPhone: string;
  customerEmail: string | null;
  itemNames: string;
  sizes: string;
  totalAmount: string;
  discount: number;
  saleClosedBy: string;
  createdAt: string;
  remarks: string | null;
}

interface SalesListResponse {
  content: SaleRow[];
  totalElements: number;
  page: number;
  totalPages: number;
  counts: Record<string, number>;
}

const TABS: Array<{ source: SaleSource | null; label: string }> = [
  { source: SaleSource.WEBSITE, label: 'Website' },
  { source: SaleSource.ADMIN, label: 'Admin' },
  { source: SaleSource.WHATSAPP, label: 'WhatsApp' },
  { source: SaleSource.CUSTOM, label: 'Custom' },
  { source: null, label: 'All' },
];

const SORTS: Array<{ value: string; label: string; sort: SalesListQuery['sort']; direction: SalesListQuery['direction'] }> = [
  { value: 'createdAt:desc', label: 'Newest first', sort: 'createdAt', direction: 'desc' },
  { value: 'createdAt:asc', label: 'Oldest first', sort: 'createdAt', direction: 'asc' },
  { value: 'totalAmount:desc', label: 'Amount: high to low', sort: 'totalAmount', direction: 'desc' },
  { value: 'totalAmount:asc', label: 'Amount: low to high', sort: 'totalAmount', direction: 'asc' },
];

const NO_EMAIL_MSG = 'No email on file for this customer — add one via phone lookup or edit the customer record.';
const SEARCH_DELAY_MS = 300;

function label<T extends string>(labels: Record<T, string>, value: string): string {
  return (labels as Record<string, string>)[value] ?? value;
}

export default function SalesPage() {
  return (
    <Suspense fallback={<div style={{ padding: 48, textAlign: 'center' }}><LoadingGecko label="Loading sales…" /></div>}>
      <SalesList />
    </Suspense>
  );
}

function SalesList() {
  const router = useRouter();
  const pathname = usePathname();
  const searchParams = useSearchParams();
  const queryString = searchParams.toString();
  const query = parseSalesListQuery(new URLSearchParams(queryString));

  const [reloadKey, setReloadKey] = useState(0);
  // Each result remembers which request it answers; a result for another URL means a load is in flight.
  const requestKey = `${queryString}#${reloadKey}`;
  const [result, setResult] = useState<{ key: string; data: SalesListResponse | null; error: string | null } | null>(null);
  const [dismissedError, setDismissedError] = useState<string | null>(null);
  const loading = result?.key !== requestKey;
  const data = result?.data ?? null;
  const error = result && result.error !== null && dismissedError !== result.key ? result.error : null;
  const [searchText, setSearchText] = useState(query.q);

  const [sendingEmail, setSendingEmail] = useState<Record<string, boolean>>({});
  const [rowFeedback, setRowFeedback] = useState<Record<string, { type: 'success' | 'error'; message: string }>>({});

  /** Any change other than paging goes back to page 1. */
  function updateQuery(patch: Partial<SalesListQuery>) {
    const next = { ...query, page: 0, ...patch };
    const params = toUrlParams(next).toString();
    router.replace(params ? `${pathname}?${params}` : pathname, { scroll: false });
  }

  useEffect(() => {
    const controller = new AbortController();
    fetch(`/api/sales/list?${queryString}`, { signal: controller.signal, cache: 'no-store' })
      .then(async (res) => {
        const body: unknown = await res.json().catch(() => null);
        if (!res.ok) {
          const message = body && typeof body === 'object' && 'error' in body && typeof body.error === 'string'
            ? body.error : "Couldn't load sales.";
          throw new Error(message);
        }
        setResult({ key: requestKey, data: body as SalesListResponse, error: null });
      })
      .catch((err: unknown) => {
        if (controller.signal.aborted) return;
        logger.error('Failed to load sales list', { error: String(err) });
        setResult({
          key: requestKey,
          data: null,
          error: err instanceof Error ? err.message : "Couldn't load sales. Check your connection.",
        });
      });
    return () => controller.abort();
  }, [queryString, requestKey]);

  // Typing updates the URL after a short pause, so each keystroke doesn't fire a request.
  useEffect(() => {
    if (searchText.trim() === query.q) return;
    const timer = setTimeout(() => updateQuery({ q: searchText.trim() }), SEARCH_DELAY_MS);
    return () => clearTimeout(timer);
    // updateQuery is rebuilt each render; the effect only needs to follow the text.
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [searchText]);

  const sales = data?.content ?? [];
  const hasFilters = Boolean(query.q || query.paymentStatus || query.saleStatus || query.deliveryStatus || query.from || query.to);
  const sortValue = `${query.sort}:${query.direction}`;

  function handleDownloadInvoice(invoiceNumber: string) {
    window.open(`/dashboard/sales/${encodeURIComponent(invoiceNumber)}/invoice`, '_blank');
  }

  function getWhatsAppUrl(sale: SaleRow) {
    const cleanPhone = sale.customerPhone.replace(/\D/g, '');
    const phoneWithCountry = cleanPhone.length === 10 ? `91${cleanPhone}` : cleanPhone;
    const msg = `Hello ${sale.customerName}, here are your Ficcado order details for Invoice #${sale.invoiceNumber}. Total Amount: ${formatINR(sale.totalAmount)}. Thank you for shopping with us!`;
    return `https://wa.me/${phoneWithCountry}?text=${encodeURIComponent(msg)}`;
  }

  function dismissFeedback(inv: string) {
    setRowFeedback((prev) => { const n = { ...prev }; delete n[inv]; return n; });
  }

  async function handleSendConfirmation(sale: SaleRow) {
    const inv = sale.invoiceNumber;
    setSendingEmail((prev) => ({ ...prev, [inv]: true }));
    dismissFeedback(inv);
    try {
      const res = await fetch(`/api/sales/${encodeURIComponent(inv)}/send-confirmation`, { method: 'POST' });
      const body = await res.json();
      setRowFeedback((prev) => ({
        ...prev,
        [inv]: res.ok
          ? { type: 'success', message: `Confirmation sent to ${body.sentTo}` }
          : { type: 'error', message: body.detail || body.error || 'Failed to send email.' },
      }));
    } catch (err) {
      logger.error('Failed to send confirmation email', { invoiceNumber: inv, error: String(err) });
      setRowFeedback((prev) => ({ ...prev, [inv]: { type: 'error', message: "Couldn't connect. Try again." } }));
    } finally {
      setSendingEmail((prev) => ({ ...prev, [inv]: false }));
    }
  }

  const emptyState = (
    <div className="empty-state">
      <div style={{ fontSize: 28 }}>◆</div>
      <div className="empty-state-title">No sales found</div>
      <div style={{ fontSize: 13, color: 'var(--color-ink-muted)' }}>
        {hasFilters ? 'Try clearing the filters.' : 'Click "+ New Sale" to record a sale.'}
      </div>
    </div>
  );

  return (
    <div>
      <MobileBackButton />

      <div className="page-header">
        <div>
          <h1 className="page-title">Sales</h1>
          <div className="page-subtitle">{data ? `${data.totalElements} sales` : '—'}</div>
        </div>
        <Link href="/dashboard/sales/new" className="btn btn-primary">+ New Sale</Link>
      </div>

      {error && <ErrorMessage message={error} variant="error" onDismiss={() => setDismissedError(requestKey)} />}

      {/* Source tabs */}
      <div role="tablist" aria-label="Sale source" style={{ display: 'flex', gap: 6, flexWrap: 'wrap', marginBottom: 12 }}>
        {TABS.map((tab) => {
          const active = query.source === tab.source;
          const count = data?.counts[tab.source ?? 'ALL'];
          return (
            <button
              key={tab.label}
              role="tab"
              aria-selected={active}
              className={`btn btn-sm ${active ? 'btn-primary' : 'btn-ghost'}`}
              onClick={() => updateQuery({ source: tab.source })}
            >
              {tab.label}
              <span className="badge" style={{ marginLeft: 6, fontSize: 11 }}>{count ?? '…'}</span>
            </button>
          );
        })}
      </div>

      {/* Filters */}
      <div style={{ display: 'flex', gap: 10, marginBottom: 16, flexWrap: 'wrap', alignItems: 'center' }}>
        <div className="search-bar" style={{ flex: 1, minWidth: 220 }}>
          <span style={{ color: 'var(--color-ink-muted)' }}>⌕</span>
          <input
            type="text"
            aria-label="Search sales"
            placeholder="Invoice, transaction / Razorpay ID, name, phone, email…"
            value={searchText}
            onChange={(e) => setSearchText(e.target.value)}
          />
        </div>
        <select className="form-select" style={{ width: 160 }} aria-label="Payment status"
          value={query.paymentStatus ?? ''}
          onChange={(e) => updateQuery({ paymentStatus: (e.target.value || null) as PaymentStatus | null })}>
          <option value="">All payments</option>
          {PAYMENT_STATUS_OPTIONS.map((o) => <option key={o.value} value={o.value}>{o.label}</option>)}
        </select>
        <select className="form-select" style={{ width: 190 }} aria-label="Sale status"
          value={query.saleStatus ?? ''}
          onChange={(e) => updateQuery({ saleStatus: (e.target.value || null) as SaleStatus | null })}>
          <option value="">All sale statuses</option>
          {SALE_STATUS_OPTIONS.map((o) => <option key={o.value} value={o.value}>{o.label}</option>)}
        </select>
        <select className="form-select" style={{ width: 190 }} aria-label="Delivery status"
          value={query.deliveryStatus ?? ''}
          onChange={(e) => updateQuery({ deliveryStatus: (e.target.value || null) as DeliveryStatus | null })}>
          <option value="">All delivery statuses</option>
          {DELIVERY_STATUS_OPTIONS.map((o) => <option key={o.value} value={o.value}>{o.label}</option>)}
        </select>
        <label style={{ fontSize: 12, display: 'flex', gap: 4, alignItems: 'center' }}>
          From
          <input type="date" className="form-input" aria-label="From date" value={query.from ?? ''}
            onChange={(e) => updateQuery({ from: e.target.value || null })} />
        </label>
        <label style={{ fontSize: 12, display: 'flex', gap: 4, alignItems: 'center' }}>
          To
          <input type="date" className="form-input" aria-label="To date" value={query.to ?? ''}
            onChange={(e) => updateQuery({ to: e.target.value || null })} />
        </label>
        <select className="form-select" style={{ width: 180 }} aria-label="Sort"
          value={sortValue}
          onChange={(e) => {
            const chosen = SORTS.find((s) => s.value === e.target.value);
            if (chosen) updateQuery({ sort: chosen.sort, direction: chosen.direction });
          }}>
          {SORTS.map((s) => <option key={s.value} value={s.value}>{s.label}</option>)}
        </select>
        {hasFilters && (
          <button className="btn btn-ghost btn-sm" onClick={() => {
            setSearchText('');
            updateQuery({ q: '', paymentStatus: null, saleStatus: null, deliveryStatus: null, from: null, to: null });
          }}>✕ Clear filters</button>
        )}
        <button className="btn btn-ghost btn-sm" onClick={() => setReloadKey((k) => k + 1)} disabled={loading}>↻ Refresh</button>
      </div>

      {/* ── Mobile Card List View ── */}
      <div className="mobile-only">
        {loading ? (
          <div className="card" style={{ padding: 36, textAlign: 'center' }}><LoadingGecko label="Loading sales…" /></div>
        ) : sales.length === 0 ? (
          <div className="card">{emptyState}</div>
        ) : (
          <div className="mobile-card-list">
            {sales.map((sale) => (
              <div key={sale.id} className="mobile-data-card">
                <div className="mobile-data-card-header">
                  <span style={{ fontFamily: 'var(--font-display)', fontWeight: 700, color: 'var(--color-brand-primary)', fontSize: 14 }}>
                    {sale.invoiceNumber}
                  </span>
                  <StatusBadge status={label(PAYMENT_STATUS_LABELS, sale.paymentStatus)} />
                </div>
                <div style={{ fontSize: 11, color: 'var(--color-ink-muted)', marginBottom: 6 }}>
                  {sale.saleSource ? SALE_SOURCE_LABELS[sale.saleSource] : '—'}
                  {sale.remarks ? ` · ${sale.remarks}` : ''}
                </div>
                <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'flex-start' }}>
                  <div>
                    <div style={{ fontWeight: 600, fontSize: 14 }}>{sale.customerName || '—'}</div>
                    <div style={{ fontSize: 12, color: 'var(--color-ink-muted)' }}>📞 {sale.customerPhone || '—'}</div>
                    {sale.customerEmail && <div style={{ fontSize: 11, color: 'var(--color-ink-muted)' }}>✉ {sale.customerEmail}</div>}
                  </div>
                  <div style={{ fontWeight: 700, fontSize: 15, fontFamily: 'var(--font-display)' }}>{formatINR(sale.totalAmount)}</div>
                </div>
                <div style={{ fontSize: 12, color: 'var(--color-ink-muted)', marginTop: 2 }}>
                  <strong>Items:</strong> {sale.itemNames || '—'} ({sale.sizes || '—'})
                </div>
                <div style={{ display: 'flex', alignItems: 'center', justifyContent: 'space-between', marginTop: 4, gap: 4 }}>
                  <StatusBadge status={label(SALE_STATUS_LABELS, sale.saleStatus)} />
                  <StatusBadge status={label(DELIVERY_STATUS_LABELS, sale.deliveryStatus)} />
                  <span style={{ fontSize: 11, color: 'var(--color-ink-muted)' }}>{formatISTDateTime(sale.createdAt)}</span>
                </div>
                {rowFeedback[sale.invoiceNumber] && (
                  <ErrorMessage
                    message={rowFeedback[sale.invoiceNumber].message}
                    variant={rowFeedback[sale.invoiceNumber].type}
                    onDismiss={() => dismissFeedback(sale.invoiceNumber)}
                  />
                )}
                <div className="mobile-data-card-actions">
                  <Link href={`/dashboard/sales/${sale.invoiceNumber}`} className="btn btn-ghost btn-sm" style={{ flex: 1, justifyContent: 'center' }}>✎ Edit / View</Link>
                  <button onClick={() => handleDownloadInvoice(sale.invoiceNumber)} className="btn btn-ghost btn-sm" title="Download Invoice" style={{ color: 'var(--color-brand-primary)' }}>⬇ PDF</button>
                  {sale.customerEmail ? (
                    <button onClick={() => handleSendConfirmation(sale)} disabled={sendingEmail[sale.invoiceNumber]} className="btn btn-ghost btn-sm" style={{ color: 'var(--color-success)' }}>
                      {sendingEmail[sale.invoiceNumber] ? '…' : '✉ Email'}
                    </button>
                  ) : null}
                  <a href={getWhatsAppUrl(sale)} target="_blank" rel="noopener noreferrer" className="btn btn-ghost btn-sm" style={{ color: '#25D366' }}>💬 WA</a>
                </div>
              </div>
            ))}
          </div>
        )}
      </div>

      {/* ── Desktop Table View ── */}
      <div className="desktop-only card" style={{ padding: 0, overflow: 'hidden' }}>
        {loading ? (
          <div style={{ padding: 48, textAlign: 'center' }}><LoadingGecko label="Loading sales…" /></div>
        ) : sales.length === 0 ? emptyState : (
          <div style={{ overflowX: 'auto' }}>
            <table className="data-table">
              <thead>
                <tr>
                  <th>Invoice</th>
                  <th>Source</th>
                  <th>Customer</th>
                  <th>Items</th>
                  <th>Amount</th>
                  <th>Payment</th>
                  <th>Status</th>
                  <th>Delivery</th>
                  <th>Closed By</th>
                  <th>Date</th>
                  <th style={{ minWidth: 120 }}>Actions</th>
                </tr>
              </thead>
              <tbody>
                {sales.map((sale) => (
                  <React.Fragment key={sale.id}>
                    <tr>
                      <td>
                        <span style={{ fontFamily: 'var(--font-display)', fontWeight: 700, color: 'var(--color-brand-primary)', fontSize: 13 }}>
                          {sale.invoiceNumber}
                        </span>
                        {sale.remarks && <div style={{ fontSize: 11, color: 'var(--color-ink-muted)', marginTop: 2 }}>{sale.remarks}</div>}
                        {sale.discount > 0 && (
                          <div style={{ fontSize: 10, color: 'var(--color-error)', marginTop: 2 }}>−{formatINR(sale.discount)} disc.</div>
                        )}
                      </td>
                      <td>{sale.saleSource ? SALE_SOURCE_LABELS[sale.saleSource] : '—'}</td>
                      <td>
                        <div style={{ fontWeight: 500 }}>{sale.customerName || '—'}</div>
                        <div style={{ fontSize: 12, color: 'var(--color-ink-muted)' }}>{sale.customerPhone || '—'}</div>
                        {sale.customerEmail && <div style={{ fontSize: 11, color: 'var(--color-ink-muted)' }}>✉ {sale.customerEmail}</div>}
                      </td>
                      <td>
                        <div className="truncate" style={{ maxWidth: 180 }} title={sale.itemNames}>{sale.itemNames || '—'}</div>
                        <div style={{ fontSize: 12, color: 'var(--color-ink-muted)' }}>{sale.sizes || '—'}</div>
                      </td>
                      <td className="tabular-nums" style={{ fontWeight: 600 }}>{formatINR(sale.totalAmount)}</td>
                      <td><StatusBadge status={label(PAYMENT_STATUS_LABELS, sale.paymentStatus)} /></td>
                      <td><StatusBadge status={label(SALE_STATUS_LABELS, sale.saleStatus)} /></td>
                      <td><StatusBadge status={label(DELIVERY_STATUS_LABELS, sale.deliveryStatus)} /></td>
                      <td>
                        {sale.saleClosedBy
                          ? <span className="badge badge-success" style={{ fontSize: 11 }}>👤 {sale.saleClosedBy}</span>
                          : <span style={{ color: 'var(--color-ink-muted)', fontSize: 12 }}>—</span>}
                      </td>
                      <td style={{ fontSize: 12, color: 'var(--color-ink-muted)' }}>{formatISTDateTime(sale.createdAt)}</td>
                      <td>
                        <div style={{ display: 'flex', gap: 4, flexWrap: 'wrap', alignItems: 'center' }}>
                          <Link href={`/dashboard/sales/${sale.invoiceNumber}`} className="btn btn-icon btn-sm" title="View / Edit">→</Link>
                          <button className="btn btn-icon btn-sm" title="Download Invoice PDF" onClick={() => handleDownloadInvoice(sale.invoiceNumber)} style={{ color: 'var(--color-brand-primary)' }}>⬇</button>
                          {sale.customerEmail ? (
                            <button className="btn btn-icon btn-sm" title={`Send confirmation email to ${sale.customerEmail}`}
                              onClick={() => handleSendConfirmation(sale)} disabled={sendingEmail[sale.invoiceNumber]} style={{ color: 'var(--color-success)' }}>
                              {sendingEmail[sale.invoiceNumber] ? <LoadingGecko size="inline" label="" /> : '✉'}
                            </button>
                          ) : (
                            <button className="btn btn-icon btn-sm" title={NO_EMAIL_MSG} disabled style={{ color: 'var(--color-ink-muted)', cursor: 'not-allowed', opacity: 0.45 }}>✉</button>
                          )}
                        </div>
                      </td>
                    </tr>
                    {rowFeedback[sale.invoiceNumber] && (
                      <tr>
                        <td colSpan={11} style={{ padding: '4px 12px 8px' }}>
                          <ErrorMessage
                            message={rowFeedback[sale.invoiceNumber].message}
                            variant={rowFeedback[sale.invoiceNumber].type}
                            onDismiss={() => dismissFeedback(sale.invoiceNumber)}
                          />
                        </td>
                      </tr>
                    )}
                  </React.Fragment>
                ))}
              </tbody>
            </table>
          </div>
        )}
      </div>

      {/* Pagination */}
      {data && data.totalPages > 1 && (
        <div style={{ display: 'flex', gap: 10, justifyContent: 'center', alignItems: 'center', marginTop: 16 }}>
          <button className="btn btn-ghost btn-sm" disabled={query.page === 0 || loading}
            onClick={() => updateQuery({ page: query.page - 1 })}>← Previous</button>
          <span style={{ fontSize: 13 }}>Page {query.page + 1} of {data.totalPages}</span>
          <button className="btn btn-ghost btn-sm" disabled={query.page + 1 >= data.totalPages || loading}
            onClick={() => updateQuery({ page: query.page + 1 })}>Next →</button>
        </div>
      )}
    </div>
  );
}
