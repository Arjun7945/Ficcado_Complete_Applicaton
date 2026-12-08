import type { StatusLabel, StatusTone } from '@/lib/orderStatus';

const TONE_CLASSES: Record<StatusTone, string> = {
  success: 'bg-[var(--primary-light)] text-[var(--accent-green)] border-[var(--accent-green)]/30',
  danger: 'bg-[var(--bg-surface-alt)] text-[var(--accent-red)] border-[var(--accent-red)]/30',
  progress: 'bg-[var(--primary-light)] text-[var(--primary)] border-[var(--accent-ice)]',
};

export default function OrderStatusBadge({ status }: { status: StatusLabel }) {
  return (
    <span className={`text-[10px] font-bold px-2.5 py-0.5 rounded-full border ${TONE_CLASSES[status.tone]}`}>
      {status.label}
    </span>
  );
}
