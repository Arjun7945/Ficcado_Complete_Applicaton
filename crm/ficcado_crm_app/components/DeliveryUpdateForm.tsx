'use client';
/**
 * components/DeliveryUpdateForm.tsx
 * Delivery status and tracking for one sale (Phase 2 C4). Calls PATCH /api/sales/{invoice}/delivery,
 * the only edit the backend allows on website, WhatsApp and custom sales, and the only path that
 * changes delivery status on any sale, so every change is recorded in the status history.
 */
import { useState } from 'react';
import LoadingGecko from '@/components/LoadingGecko';
import { DELIVERY_STATUS_OPTIONS } from '@/lib/enums';

export interface DeliveryDetails {
  deliveryStatus: string;
  courierName?: string | null;
  trackingNumber?: string | null;
  trackingUrl?: string | null;
  expectedDeliveryDate?: string | null;
}

interface Props {
  invoiceNumber: string;
  initial: DeliveryDetails;
  disabled?: boolean;
  onSaved: () => void;
}

export default function DeliveryUpdateForm({ invoiceNumber, initial, disabled, onSaved }: Props) {
  const [deliveryStatus, setDeliveryStatus] = useState(initial.deliveryStatus);
  const [courierName, setCourierName] = useState(initial.courierName ?? '');
  const [trackingNumber, setTrackingNumber] = useState(initial.trackingNumber ?? '');
  const [trackingUrl, setTrackingUrl] = useState(initial.trackingUrl ?? '');
  const [expectedDeliveryDate, setExpectedDeliveryDate] = useState(initial.expectedDeliveryDate ?? '');
  const [note, setNote] = useState('');
  const [saving, setSaving] = useState(false);
  const [message, setMessage] = useState<{ kind: 'error' | 'success'; text: string } | null>(null);

  async function handleSubmit(e: React.FormEvent) {
    e.preventDefault();
    setSaving(true);
    setMessage(null);
    try {
      const res = await fetch(`/api/sales/${encodeURIComponent(invoiceNumber)}/delivery`, {
        method: 'PATCH',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({ deliveryStatus, courierName, trackingNumber, trackingUrl, expectedDeliveryDate, note }),
      });
      const data = (await res.json()) as { error?: string };
      if (!res.ok) {
        setMessage({ kind: 'error', text: data.error || "Couldn't update delivery." });
        return;
      }
      setNote('');
      setMessage({ kind: 'success', text: 'Delivery details saved.' });
      onSaved();
    } catch {
      setMessage({ kind: 'error', text: "Couldn't update delivery. Check your internet connection." });
    } finally {
      setSaving(false);
    }
  }

  return (
    <form onSubmit={handleSubmit} className="card" style={{ marginBottom: 24 }}>
      <h2 style={{ fontFamily: 'var(--font-display)', fontSize: 16, marginBottom: 16, borderBottom: '1px solid var(--color-border)', paddingBottom: 8 }}>
        Delivery &amp; Tracking
      </h2>
      <fieldset disabled={disabled || saving} style={{ border: 'none', padding: 0, margin: 0 }}>
        <div className="grid-form-2">
          <div className="form-group">
            <label className="form-label" htmlFor="delivery-status">Delivery Status</label>
            <select id="delivery-status" className="form-select" value={deliveryStatus} onChange={(e) => setDeliveryStatus(e.target.value)}>
              {DELIVERY_STATUS_OPTIONS.map(({ value, label }) => <option key={value} value={value}>{label}</option>)}
            </select>
          </div>
          <div className="form-group">
            <label className="form-label" htmlFor="courier-name">Courier</label>
            <input id="courier-name" className="form-input" maxLength={100} value={courierName} onChange={(e) => setCourierName(e.target.value)} />
          </div>
          <div className="form-group">
            <label className="form-label" htmlFor="tracking-number">Tracking Number</label>
            <input id="tracking-number" className="form-input" maxLength={100} value={trackingNumber} onChange={(e) => setTrackingNumber(e.target.value)} />
          </div>
          <div className="form-group">
            <label className="form-label" htmlFor="tracking-url">Tracking Link</label>
            <input id="tracking-url" type="url" className="form-input" maxLength={500} placeholder="https://" value={trackingUrl} onChange={(e) => setTrackingUrl(e.target.value)} />
          </div>
          <div className="form-group">
            <label className="form-label" htmlFor="expected-date">Expected Delivery Date</label>
            <input id="expected-date" type="date" className="form-input" value={expectedDeliveryDate} onChange={(e) => setExpectedDeliveryDate(e.target.value)} />
          </div>
          <div className="form-group">
            <label className="form-label" htmlFor="delivery-note">Note (optional)</label>
            <input id="delivery-note" className="form-input" maxLength={500} value={note} onChange={(e) => setNote(e.target.value)} />
          </div>
        </div>
        {message && (
          <p role={message.kind === 'error' ? 'alert' : 'status'} style={{ fontSize: 13, color: message.kind === 'error' ? 'var(--color-danger, #b00020)' : 'var(--color-success, #1b7f3b)' }}>
            {message.text}
          </p>
        )}
        <div style={{ display: 'flex', justifyContent: 'flex-end', marginTop: 12 }}>
          <button type="submit" className="btn btn-primary" disabled={disabled || saving}>
            {saving ? <LoadingGecko size="inline" label="Saving..." /> : 'Save Delivery'}
          </button>
        </div>
      </fieldset>
    </form>
  );
}
