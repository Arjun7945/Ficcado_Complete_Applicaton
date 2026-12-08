'use client';
/**
 * app/(app)/dashboard/sales/[id]/invoice/page.tsx
 * Printable invoice for one sale. URL: /dashboard/sales/[invoiceNumber]/invoice
 */
import { useEffect, useState, use } from 'react';
import { useRouter } from 'next/navigation';
import LoadingGecko from '@/components/LoadingGecko';
import { formatISTDateTime } from '@/lib/dateUtils';
import { PAYMENT_MODE_LABELS, PAYMENT_STATUS_LABELS, SALE_SOURCE_LABELS } from '@/lib/enums';
import { displayText, formatINR } from '@/lib/format';
import { invoiceRows, invoiceTotals, type InvoiceSale } from '@/lib/invoice';
import { STORE_DETAILS } from '@/lib/storeConfig';

interface InvoiceViewSale extends InvoiceSale {
  id: number;
  invoiceNumber: string;
  createdAt: string;
  saleSource: string | null;
  customerName: string;
  customerPhone: string;
  customerEmail: string | null;
  customerAddress: string | null;
  modeOfPayment: string | null;
  transactionId: string | null;
  razorpayOrderId: string | null;
}

type LoadState =
  | { kind: 'loading' }
  | { kind: 'error'; message: string }
  | { kind: 'ready'; sale: InvoiceViewSale };

function labelFor(labels: Record<string, string>, value: string | null | undefined): string {
  return value ? labels[value] ?? displayText(value) : displayText(value);
}

const cell = { padding: '10px 12px' } as const;
const muted = { color: '#666' } as const;

export default function InvoicePage({ params }: { params: Promise<{ id: string }> }) {
  const { id } = use(params);
  const router = useRouter();
  const [state, setState] = useState<LoadState>({ kind: 'loading' });

  useEffect(() => {
    fetch(`/api/invoice/${encodeURIComponent(id)}`)
      .then(async (r) => {
        if (r.status === 401) {
          router.replace('/login');
          return;
        }
        const body = (await r.json()) as { sale?: InvoiceViewSale; error?: string };
        if (!r.ok || !body.sale) {
          setState({ kind: 'error', message: body.error || "Couldn't load this invoice." });
          return;
        }
        setState({ kind: 'ready', sale: body.sale });
      })
      .catch(() => setState({ kind: 'error', message: "Couldn't load this invoice. Check your connection and try again." }));
  }, [id, router]);

  if (state.kind === 'loading') return <LoadingGecko size="full" label="Preparing invoice…" />;
  if (state.kind === 'error') return <div role="alert" style={{ padding: 32, color: '#b00020' }}>{state.message}</div>;

  const { sale } = state;
  const rows = invoiceRows(sale);
  const totals = invoiceTotals(sale);
  const storeLines = [
    STORE_DETAILS.address,
    STORE_DETAILS.phone && `Phone: ${STORE_DETAILS.phone}`,
    STORE_DETAILS.email && `Email: ${STORE_DETAILS.email}`,
    STORE_DETAILS.gstin && `GSTIN: ${STORE_DETAILS.gstin}`,
  ].filter(Boolean);

  return (
    <div style={{ fontFamily: "'Inter', sans-serif", maxWidth: 760, margin: '0 auto', padding: '32px 24px', background: '#fff', color: '#111', minHeight: '100vh' }}>
      <style>{`@media print { .no-print { display: none !important; } }`}</style>

      <div className="no-print" style={{ marginBottom: 24, display: 'flex', gap: 10 }}>
        <button onClick={() => window.print()} style={{ padding: '8px 18px', background: '#2B62C6', color: '#fff', border: 'none', borderRadius: 8, cursor: 'pointer', fontWeight: 600, fontSize: 14 }}>
          Print / Save as PDF
        </button>
        <button onClick={() => window.history.back()} style={{ padding: '8px 18px', background: '#eee', color: '#333', border: 'none', borderRadius: 8, cursor: 'pointer', fontWeight: 600, fontSize: 14 }}>
          ← Back
        </button>
      </div>

      <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'flex-start', marginBottom: 24, gap: 24 }}>
        <div>
          <h1 style={{ fontSize: 28, fontWeight: 800, margin: 0, color: '#2B62C6', letterSpacing: '-0.03em' }}>FICCADO</h1>
          {STORE_DETAILS.legalName && <div style={{ fontSize: 13, fontWeight: 700, marginTop: 4 }}>{STORE_DETAILS.legalName}</div>}
          {storeLines.map((line) => (
            <div key={line} style={{ fontSize: 12, ...muted, marginTop: 2, maxWidth: 300 }}>{line}</div>
          ))}
        </div>
        <div style={{ textAlign: 'right', fontSize: 12 }}>
          <div style={{ fontSize: 22, fontWeight: 800 }}>INVOICE</div>
          <div style={{ fontSize: 15, fontWeight: 700, color: '#2B62C6', marginTop: 2 }}>{sale.invoiceNumber}</div>
          <div style={{ ...muted, marginTop: 4 }}>Date: {formatISTDateTime(sale.createdAt)}</div>
          <div style={{ ...muted, marginTop: 2 }}>Order ID: {sale.id}</div>
          <div style={{ ...muted, marginTop: 2 }}>Source: {labelFor(SALE_SOURCE_LABELS, sale.saleSource)}</div>
        </div>
      </div>

      <hr style={{ border: 'none', borderTop: '2px solid #2B62C6', marginBottom: 20 }} />

      <div style={{ marginBottom: 20 }}>
        <div style={{ fontWeight: 700, fontSize: 12, letterSpacing: '0.1em', ...muted, marginBottom: 6 }}>BILL TO</div>
        <div style={{ fontSize: 15, fontWeight: 700 }}>{displayText(sale.customerName)}</div>
        <div style={{ fontSize: 13, color: '#444', marginTop: 2 }}>Phone: {displayText(sale.customerPhone)}</div>
        <div style={{ fontSize: 13, color: '#444', marginTop: 2 }}>Email: {displayText(sale.customerEmail)}</div>
        <div style={{ fontSize: 13, color: '#444', marginTop: 2, maxWidth: 360 }}>Address: {displayText(sale.customerAddress)}</div>
      </div>

      <table style={{ width: '100%', borderCollapse: 'collapse', marginBottom: 20, fontSize: 13 }}>
        <thead>
          <tr style={{ background: '#f0f4ff', borderBottom: '2px solid #2B62C6' }}>
            <th style={{ ...cell, textAlign: 'left' }}>Product</th>
            <th style={{ ...cell, textAlign: 'left' }}>Size / Colour</th>
            <th style={{ ...cell, textAlign: 'center' }}>Qty</th>
            <th style={{ ...cell, textAlign: 'right' }}>Unit price</th>
            <th style={{ ...cell, textAlign: 'right' }}>Amount</th>
          </tr>
        </thead>
        <tbody>
          {rows.map((row) => (
            <tr key={row.key} style={{ borderBottom: '1px solid #eee' }}>
              <td style={cell}>{row.name}</td>
              <td style={cell}>{row.variant}</td>
              <td style={{ ...cell, textAlign: 'center' }}>{row.quantity}</td>
              <td style={{ ...cell, textAlign: 'right' }}>{formatINR(row.unitPrice)}</td>
              <td style={{ ...cell, textAlign: 'right' }}>{formatINR(row.lineTotal)}</td>
            </tr>
          ))}
        </tbody>
      </table>

      <table style={{ marginLeft: 'auto', fontSize: 13, borderCollapse: 'collapse', minWidth: 280, marginBottom: 20 }}>
        <tbody>
          <tr><td style={{ padding: '4px 12px', ...muted }}>Subtotal</td><td style={{ padding: '4px 12px', textAlign: 'right' }}>{formatINR(totals.subtotal)}</td></tr>
          <tr><td style={{ padding: '4px 12px', ...muted }}>Discount</td><td style={{ padding: '4px 12px', textAlign: 'right' }}>− {formatINR(totals.discount)}</td></tr>
          <tr><td style={{ padding: '4px 12px', ...muted }}>Delivery</td><td style={{ padding: '4px 12px', textAlign: 'right' }}>{formatINR(totals.delivery)}</td></tr>
          <tr style={{ borderTop: '2px solid #2B62C6' }}><td style={{ padding: '8px 12px', fontWeight: 700 }}>Grand total</td><td style={{ padding: '8px 12px', textAlign: 'right', fontWeight: 800, fontSize: 16 }}>{formatINR(totals.grandTotal)}</td></tr>
          <tr><td style={{ padding: '4px 12px', ...muted }}>Paid</td><td style={{ padding: '4px 12px', textAlign: 'right' }}>{formatINR(totals.paid)}</td></tr>
          <tr><td style={{ padding: '4px 12px', fontWeight: 700 }}>Amount due</td><td style={{ padding: '4px 12px', textAlign: 'right', fontWeight: 700 }}>{formatINR(totals.due)}</td></tr>
        </tbody>
      </table>

      <div style={{ background: '#f8faff', borderRadius: 8, padding: '14px 16px', marginBottom: 24, fontSize: 13, display: 'grid', gridTemplateColumns: '1fr 1fr', gap: 8 }}>
        <div><span style={muted}>Payment status:</span> <strong>{labelFor(PAYMENT_STATUS_LABELS, sale.paymentStatus)}</strong></div>
        <div><span style={muted}>Payment method:</span> <strong>{labelFor(PAYMENT_MODE_LABELS, sale.modeOfPayment)}</strong></div>
        <div><span style={muted}>Transaction ID:</span> <strong>{displayText(sale.transactionId)}</strong></div>
        <div><span style={muted}>Razorpay order:</span> <strong>{displayText(sale.razorpayOrderId)}</strong></div>
      </div>

      <hr style={{ border: 'none', borderTop: '1px solid #ddd', marginBottom: 16 }} />
      <div style={{ textAlign: 'center', fontSize: 12, color: '#999' }}>Thank you for shopping with Ficcado.</div>
    </div>
  );
}
