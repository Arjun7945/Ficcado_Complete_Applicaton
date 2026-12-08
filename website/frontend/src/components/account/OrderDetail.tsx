'use client';

// =============================================================================
// OrderDetail — one order's status, tracking and timeline for its owner (Phase 2 W3)
// =============================================================================

import { useEffect, useState } from 'react';
import Link from 'next/link';
import { Loader2, RefreshCw, Truck } from 'lucide-react';
import { useCustomerAuth } from '@/context/CustomerAuthContext';
import { useModal } from '@/context/ModalContext';
import { getCustomerOrder, type CustomerOrderDetail } from '@/lib/api/auth';
import {
  DELIVERY_STEPS,
  deliveryStatusLabel,
  deliveryStepIndex,
  formatCalendarDate,
  paymentStatusLabel,
  trackingHref,
} from '@/lib/orderStatus';
import { formatISTDate } from '@/lib/whatsapp';
import OrderStatusBadge from '@/components/account/OrderStatusBadge';

type LoadResult =
  | { key: string; status: 'ok'; detail: CustomerOrderDetail }
  | { key: string; status: 'missing' }
  | { key: string; status: 'error' };

const panel = 'p-5 sm:p-6 rounded-3xl bg-[var(--bg-surface)] border border-[var(--border-light)] shadow-xs';
const rupees = (amount: number) => `₹${amount.toLocaleString('en-IN')}`;

export default function OrderDetail({ orderId }: { orderId: string }) {
  const { isAuthenticated, isLoading } = useCustomerAuth();
  const { openModal } = useModal();
  const [attempt, setAttempt] = useState(0);
  const [result, setResult] = useState<LoadResult | null>(null);
  const requestKey = `${orderId}:${attempt}`;

  useEffect(() => {
    if (!isAuthenticated) return;
    let cancelled = false;
    getCustomerOrder(orderId)
      .then((detail) => {
        if (cancelled) return;
        setResult(detail ? { key: requestKey, status: 'ok', detail } : { key: requestKey, status: 'missing' });
      })
      .catch(() => {
        if (!cancelled) setResult({ key: requestKey, status: 'error' });
      });
    return () => {
      cancelled = true;
    };
  }, [isAuthenticated, orderId, requestKey]);

  if (isLoading) {
    return <Centered><Loader2 size={28} className="animate-spin text-[var(--primary)]" /></Centered>;
  }

  if (!isAuthenticated) {
    return (
      <Centered>
        <h1 className="text-xl font-900 text-[var(--text-main)]">Sign in to track your order</h1>
        <p className="text-xs text-[var(--text-secondary)]">Your orders are only shown to the account that placed them.</p>
        <button
          type="button"
          onClick={() => openModal('authModal')}
          className="h-11 px-6 rounded-xl bg-[var(--primary)] hover:bg-[var(--primary-hover)] text-[var(--text-inverse)] text-xs font-bold cursor-pointer"
        >
          Sign In
        </button>
      </Centered>
    );
  }

  const current = result?.key === requestKey ? result : null;
  // While refreshing, keep showing the last loaded order.
  const shown = current ?? (result?.status === 'ok' ? result : null);
  const refreshing = current === null;

  if (!shown) {
    return (
      <Centered>
        <Loader2 size={28} className="animate-spin text-[var(--primary)]" />
        <p className="text-xs font-semibold text-[var(--text-muted)]">Loading your order...</p>
      </Centered>
    );
  }

  if (shown.status === 'error') {
    return (
      <Centered>
        <div role="alert" className="space-y-3">
          <h1 className="text-lg font-900 text-[var(--text-main)]">We couldn&apos;t load this order</h1>
          <p className="text-xs text-[var(--text-secondary)]">Please check your connection and try again.</p>
          <button
            type="button"
            onClick={() => setAttempt((n) => n + 1)}
            className="h-10 px-5 rounded-xl bg-[var(--primary)] text-[var(--text-inverse)] text-xs font-bold cursor-pointer"
          >
            Try again
          </button>
        </div>
      </Centered>
    );
  }

  if (shown.status === 'missing') {
    return (
      <Centered>
        <h1 className="text-lg font-900 text-[var(--text-main)]">Order not found</h1>
        <p className="text-xs text-[var(--text-secondary)]">We couldn&apos;t find this order in your account.</p>
        <Link href="/account" className="text-xs font-bold text-[var(--primary)] hover:underline">← Back to my orders</Link>
      </Centered>
    );
  }

  const { order, trackingUrl, expectedDeliveryDate, updatedAt, timeline } = shown.detail;
  const delivery = deliveryStatusLabel(order.deliveryStatus);
  const step = deliveryStepIndex(order.deliveryStatus);
  const trackLink = trackingHref(trackingUrl);

  return (
    <div className="max-w-3xl mx-auto px-4 py-8 space-y-5">
      <Link href="/account" className="text-xs font-bold text-[var(--primary)] hover:underline">← Back to my orders</Link>

      <header className={`${panel} flex flex-col sm:flex-row sm:items-center justify-between gap-3`}>
        <div>
          <h1 className="text-sm font-mono font-bold text-[var(--primary)]">{order.invoiceNumber}</h1>
          <p className="text-[11px] text-[var(--text-muted)] mt-0.5">Placed on {formatISTDate(new Date(order.createdAt))}</p>
        </div>
        <div className="flex items-center gap-2 flex-wrap">
          <OrderStatusBadge status={paymentStatusLabel(order.paymentStatus)} />
          <OrderStatusBadge status={delivery} />
        </div>
      </header>

      <section className={`${panel} space-y-4`} aria-label="Delivery progress">
        <h2 className="text-sm font-bold text-[var(--text-main)]">{delivery.label}</h2>
        {step >= 0 && (
          <ol className="grid grid-cols-6 gap-1">
            {DELIVERY_STEPS.map((name, i) => (
              <li key={name} className="space-y-1.5" aria-current={i === step ? 'step' : undefined}>
                <div className={`h-1.5 rounded-full ${i <= step ? 'bg-[var(--primary)]' : 'bg-[var(--border-light)]'}`} />
                <p className={`text-[10px] leading-tight ${i <= step ? 'font-bold text-[var(--text-main)]' : 'text-[var(--text-muted)]'}`}>{name}</p>
              </li>
            ))}
          </ol>
        )}
        {(order.courierPartner || order.trackingNumber || expectedDeliveryDate) && (
          <div className="text-xs text-[var(--text-secondary)] space-y-1">
            {order.courierPartner && (
              <p className="flex items-center gap-1.5">
                <Truck size={14} className="text-[var(--primary)]" />
                <span>Courier: {order.courierPartner}</span>
              </p>
            )}
            {order.trackingNumber && (
              <p>
                Tracking number: <span className="font-mono font-bold">{order.trackingNumber}</span>
                {trackLink && (
                  <a href={trackLink} target="_blank" rel="noopener noreferrer" className="ml-2 font-bold text-[var(--primary)] hover:underline">
                    Track with courier ↗
                  </a>
                )}
              </p>
            )}
            {expectedDeliveryDate && <p>Expected delivery: {formatCalendarDate(expectedDeliveryDate)}</p>}
          </div>
        )}
      </section>

      <section className={`${panel} space-y-3`} aria-label="Order timeline">
        <h2 className="text-sm font-bold text-[var(--text-main)]">Timeline</h2>
        <ol className="space-y-2 text-xs">
          <TimelineRow label="Order placed" at={order.createdAt} />
          {timeline.map((event) => (
            <TimelineRow key={`${event.status}-${event.changedAt}`} label={deliveryStatusLabel(event.status).label} at={event.changedAt} />
          ))}
        </ol>
        <div className="flex items-center justify-between pt-2 border-t border-[var(--border-light)] text-[11px] text-[var(--text-muted)]">
          <span>Last updated {formatISTDate(new Date(updatedAt))}</span>
          <button
            type="button"
            onClick={() => setAttempt((n) => n + 1)}
            disabled={refreshing}
            className="inline-flex items-center gap-1 font-bold text-[var(--primary)] disabled:opacity-50 cursor-pointer"
          >
            <RefreshCw size={12} className={refreshing ? 'animate-spin' : undefined} /> Refresh
          </button>
        </div>
      </section>

      <section className={`${panel} space-y-2 text-xs`} aria-label="Items">
        {order.lineItems.map((item) => (
          <div key={item.id} className="flex items-center justify-between">
            <span>
              <span className="font-bold text-[var(--text-main)]">{item.itemName}</span>
              <span className="ml-2 text-[var(--text-muted)]">{item.size} × {item.quantity}</span>
            </span>
            <span className="font-bold">{rupees(item.priceEach * item.quantity)}</span>
          </div>
        ))}
        <div className="pt-3 border-t border-[var(--border-light)] space-y-1">
          <p className="flex justify-between"><span>Subtotal</span><span>{rupees(order.subtotal)}</span></p>
          <p className="flex justify-between"><span>Delivery</span><span>{order.deliveryCharge > 0 ? rupees(order.deliveryCharge) : 'Free'}</span></p>
          <p className="flex justify-between text-sm font-900 text-[var(--text-main)]"><span>Total</span><span>{rupees(order.grandTotal)}</span></p>
        </div>
      </section>
    </div>
  );
}

function TimelineRow({ label, at }: { label: string; at: string }) {
  return (
    <li className="flex items-center justify-between gap-3">
      <span className="font-bold text-[var(--text-main)]">{label}</span>
      <time dateTime={at} className="text-[var(--text-muted)]">{formatISTDate(new Date(at))}</time>
    </li>
  );
}

function Centered({ children }: { children: React.ReactNode }) {
  return (
    <div className="min-h-[60vh] max-w-md mx-auto px-4 flex flex-col items-center justify-center text-center gap-4">
      {children}
    </div>
  );
}
