// =============================================================================
// Order tracking — /account/orders/[id] (Phase 2 W3)
// The order is loaded in the browser with the customer's session; the CRM only returns it to its owner.
// =============================================================================

import type { Metadata } from 'next';
import { notFound } from 'next/navigation';
import OrderDetail from '@/components/account/OrderDetail';

export const metadata: Metadata = {
  title: 'Track your order',
  robots: { index: false, follow: false },
};

interface OrderPageProps {
  params: Promise<{ id: string }>;
}

export default async function OrderPage({ params }: OrderPageProps) {
  const { id } = await params;
  if (!/^\d{1,18}$/.test(id)) {
    notFound();
  }
  return <OrderDetail orderId={id} />;
}
