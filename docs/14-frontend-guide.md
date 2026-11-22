# 14 — Frontend Architecture & Developer Guide

**Purpose**: Architecture, component patterns, state management, data fetching paradigms, browser storage compliance, and security policies for the Ficcado Storefront and CRM frontends.  
**Audience**: Frontend engineers, UI/UX designers, and full-stack developers.  
**Last-Reviewed**: 2026-11-22  

---

## 1. Frontend Application Topology

The Ficcado platform contains two distinct Next.js 14 web applications:
1. **Storefront (`website/frontend`)**:
   - Customer-facing digital commerce experience.
   - Built with Next.js 14 App Router, Tailwind CSS, Lucide icons, and Razorpay standard checkout script.
   - Runs on port `:3000` internally, served publicly through the edge gateway.
2. **CRM Back-Office (`crm/ficcado_crm_app`)**:
   - Administrative portal for inventory control, order fulfillment, reports, and staff management.
   - Built with Next.js 14, React Hook Form, TanStack Table, Recharts, and Tailwind CSS.
   - Runs on port `:3001` internally.

---

## 2. Browser Storage & Zero-Trust Token Policy

Ficcado enforces a strict browser storage policy to protect user security:

### 2.1 The Cardinal Rule
**Never store authentication tokens (JWTs, session IDs, bearer tokens, or user passwords) in `localStorage` or `sessionStorage`.**
- Storing authentication material in `localStorage` leaves tokens completely vulnerable to exfiltration by any Cross-Site Scripting (XSS) vulnerability or compromised third-party npm dependency.

### 2.2 Ambient Cookie Management
- Authentication credentials exist strictly inside `HttpOnly`, `SameSite=Lax`, and `Secure` cookies (`FICCADOSESSID`).
- JavaScript code in the browser cannot read, copy, or manipulate this cookie.
- The browser automatically attaches the cookie to all requests made to the origin.

### 2.3 Allowed Uses of `localStorage`
The only permitted uses of client browser storage in Ficcado are:
1. **Guest Cart (`ficcado_guest_cart`)**:
   - Holds selected product SKUs and quantities *only* while the user is unauthenticated.
   - Upon successful login, the frontend reads the guest cart, submits it to `/api/v1/cart/merge`, and immediately clears `localStorage.removeItem('ficcado_guest_cart')`.
2. **UI Preferences**:
   - Theme toggle (light/dark mode).
   - Dismissed marketing banners or announcement alerts.

---

## 3. Data Fetching & State Management Patterns

### 3.1 Storefront Data Fetching
- **Server Components (RSC)**: Used for initial catalog rendering and static content to optimize First Contentful Paint (FCP) and Search Engine Optimization (SEO).
- **Client Fetching (`fetch` / SWR)**:
  - Custom API client wrappers (`src/lib/api/`) handle credentials and CSRF header attachment automatically:
  ```typescript
  export async function apiRequest<T>(endpoint: string, options: RequestInit = {}): Promise<T> {
    const headers = new Headers(options.headers || {});
    headers.set('Accept', 'application/json');
    
    // Attach CSRF token on mutating requests
    if (['POST', 'PUT', 'DELETE', 'PATCH'].includes(options.method?.toUpperCase() || '')) {
      const csrfToken = getCsrfToken();
      if (csrfToken) {
        headers.set('X-CSRF-Token', csrfToken);
      }
    }

    const res = await fetch(endpoint, {
      ...options,
      credentials: 'same-origin', // Mandatory to pass ambient cookies
      headers,
    });

    if (!res.ok) {
      if (res.status === 401) {
        // Trigger session expiration event
        window.dispatchEvent(new CustomEvent('ficcado:session-expired'));
      }
      throw new ApiError(res.status, await res.text());
    }

    return res.json();
  }
  ```

### 3.2 CRM Back-Office State Management
- TanStack Query (React Query) manages asynchronous server state caching, pagination, and optimistic UI updates for warehouse transfers and inventory adjustments.
- Optimistic locking errors (`409 Conflict`) prompt the user with a notification indicating that another manager updated the item concurrently, preventing silent overwrites.

---

## 4. Razorpay Checkout Modal Integration

The storefront dynamically loads the Razorpay checkout script:
```typescript
import { loadScript } from '@/lib/utils';

export async function initiateRazorpayPayment(orderData: RazorpayOrderPayload) {
  const isLoaded = await loadScript('https://checkout.razorpay.com/v1/checkout.js');
  if (!isLoaded) {
    throw new Error('Razorpay SDK failed to load. Please check your network connection.');
  }

  const options = {
    key: process.env.NEXT_PUBLIC_RAZORPAY_KEY_ID,
    amount: orderData.amount,
    currency: orderData.currency,
    name: 'Ficcado',
    description: 'Streetwear Apparel Order',
    order_id: orderData.razorpayOrderId,
    handler: async function (response: RazorpayPaymentResponse) {
      // Submit signature verification to Payment Gateway
      await verifyPaymentSignature(response);
    },
    prefill: {
      name: orderData.customerName,
      email: orderData.customerEmail,
      contact: orderData.customerPhone,
    },
    theme: {
      color: '#000000',
    },
  };

  const paymentObject = new (window as any).Razorpay(options);
  paymentObject.open();
}
```

---

## 5. Content Security Policy (CSP) Compliance

Frontend components must adhere to the CSP headers enforced by the edge gateway:
1. **No External CDNs for Fonts or Assets**:
   All web fonts (e.g. Inter, Outfit) and static SVGs must be bundled locally or served via self-hosted Next.js font optimization (`next/font/google`).
2. **Third-Party Domain Allowlist**:
   Only `checkout.razorpay.com`, `api.razorpay.com`, and `lumberjack.razorpay.com` are permitted in script, frame, and connect directives.
3. **No Inline Event Handlers**:
   Use React synthetic event handlers (`onClick={...}`) rather than string HTML attributes (`onclick="..."`).
