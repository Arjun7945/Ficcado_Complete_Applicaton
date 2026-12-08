import type { NextConfig } from "next";
import path from "path";

// =============================================================================
// Production Safeguards — Section R1.4
// Validates essential environment configurations during production build.
// =============================================================================
const isProd = process.env.NODE_ENV === 'production';
const whatsappNumber = process.env.NEXT_PUBLIC_WHATSAPP_NUMBER;
const siteUrl = process.env.NEXT_PUBLIC_SITE_URL;

if (isProd) {
  // 1. WhatsApp Number Validation
  if (!whatsappNumber || typeof whatsappNumber !== 'string') {
    throw new Error(
      '[CRITICAL BUILD ERROR] NEXT_PUBLIC_WHATSAPP_NUMBER is required for production builds.'
    );
  }
  const cleanNumber = whatsappNumber.replace(/[^0-9]/g, '');
  if (!/^\d{10,15}$/.test(cleanNumber)) {
    throw new Error(
      `[CRITICAL BUILD ERROR] NEXT_PUBLIC_WHATSAPP_NUMBER ("${whatsappNumber}") must contain international digits only (e.g. 916282000729).`
    );
  }
  const dummyPatterns = [
    '919876543210',
    '9876543210',
    '911234567890',
    '1234567890',
    '0000000000',
    '910000000000',
  ];
  if (dummyPatterns.includes(cleanNumber)) {
    throw new Error(
      `[CRITICAL BUILD ERROR] NEXT_PUBLIC_WHATSAPP_NUMBER matches a known dummy placeholder: "${cleanNumber}". Use a real business phone number.`
    );
  }

  // 2. Site URL Validation
  if (!siteUrl || typeof siteUrl !== 'string' || !siteUrl.startsWith('https://')) {
    throw new Error(
      `[CRITICAL BUILD ERROR] NEXT_PUBLIC_SITE_URL is required and must begin with "https://" in production (got: "${siteUrl}").`
    );
  }

  // 3. Privacy Contact Email Validation (D15)
  const privacyEmail = process.env.NEXT_PUBLIC_PRIVACY_EMAIL;
  if (!privacyEmail || typeof privacyEmail !== 'string' || !/^[^\s@]+@[^\s@]+\.[^\s@]+$/.test(privacyEmail)) {
    throw new Error(
      `[CRITICAL BUILD ERROR] NEXT_PUBLIC_PRIVACY_EMAIL is required for production builds (got: "${privacyEmail}"). Configure in Vercel project environment variables or .env.local.`
    );
  }



  // 5. Rate Limit Store Validation (D2)
  const rateLimitStore = process.env.RATE_LIMIT_STORE;
  if (!rateLimitStore || (rateLimitStore !== 'upstash' && rateLimitStore !== 'memory')) {
    throw new Error(
      `[CRITICAL BUILD ERROR] RATE_LIMIT_STORE is required for production builds. Must be set to "upstash" or "memory" (got: "${rateLimitStore}").`
    );
  }
}

// Product images come from the CRM backend as absolute URLs on the gateway (Phase 1 Issue 2, option A).
// Only that origin's /api/public/items/ paths may be optimized.
const gatewayOrigin = new URL(process.env.NEXT_PUBLIC_GATEWAY_URL || 'http://localhost:8000').origin;
const gatewayIsLocal = ['localhost', '127.0.0.1'].includes(new URL(gatewayOrigin).hostname);

const nextConfig: NextConfig = {
  poweredByHeader: false, // VW-017: Suppress Next.js identification header
  turbopack: {
    root: path.resolve(__dirname),
  },
  images: {
    formats: ['image/avif', 'image/webp'],
    deviceSizes: [320, 375, 390, 412, 430, 640, 768, 820, 1024, 1280, 1536, 1920],
    imageSizes: [16, 32, 48, 64, 96, 128, 256, 384],
    minimumCacheTTL: 86400,
    remotePatterns: [new URL(`${gatewayOrigin}/api/public/items/**`)],
    // The local gateway is on localhost, which the optimizer refuses by default (SSRF guard).
    // Allowed only in development against a local gateway; production keeps the default.
    dangerouslyAllowLocalIP: !isProd && gatewayIsLocal,
  },
  async headers() {
    return [
      {
        source: '/:path*',
        headers: [
          { key: 'X-Frame-Options', value: 'DENY' },
          { key: 'X-Content-Type-Options', value: 'nosniff' },
          { key: 'Referrer-Policy', value: 'strict-origin-when-cross-origin' },
          { key: 'Permissions-Policy', value: 'camera=(), microphone=(), geolocation=(), payment=()' },
          { key: 'Strict-Transport-Security', value: 'max-age=31536000' },
          {
            key: 'Content-Security-Policy-Report-Only',
            value:
              "default-src 'self'; script-src 'self' 'unsafe-inline' https:; style-src 'self' 'unsafe-inline' https://fonts.googleapis.com; font-src 'self' data: https://fonts.gstatic.com; img-src 'self' data: blob: https:; connect-src 'self' https:; frame-src 'self'; object-src 'none'; base-uri 'self'; form-action 'self' https://api.whatsapp.com https://wa.me;",
          },
        ],
      },
      {
        source: '/api/orders',
        headers: [
          {
            key: 'Cache-Control',
            value: 'no-store, no-cache, must-revalidate, proxy-revalidate',
          },
        ],
      },
      {
        source: '/api/inquiry',
        headers: [
          {
            key: 'Cache-Control',
            value: 'no-store, no-cache, must-revalidate, proxy-revalidate',
          },
        ],
      },
      {
        source: '/api/cart/:path*',
        headers: [
          {
            key: 'Cache-Control',
            value: 'no-store, no-cache, must-revalidate, proxy-revalidate',
          },
        ],
      },
      {
        source: '/api/customer/:path*',
        headers: [
          {
            key: 'Cache-Control',
            value: 'no-store, no-cache, must-revalidate, proxy-revalidate',
          },
        ],
      },
      {
        source: '/api/v1/payments/:path*',
        headers: [
          {
            key: 'Cache-Control',
            value: 'no-store, no-cache, must-revalidate, proxy-revalidate',
          },
        ],
      },
      {
        source: '/(cart|checkout|account)/:path*',
        headers: [
          {
            key: 'Cache-Control',
            value: 'no-store, no-cache, must-revalidate, proxy-revalidate',
          },
        ],
      },
      {
        source: '/images/:path*',
        headers: [
          {
            key: 'Cache-Control',
            value: 'public, max-age=86400, stale-while-revalidate=604800', // VW-018: 1d cache + 7d SWR for unversioned static assets
          },
        ],
      },
      {
        source: '/(about|faq|privacy|terms|shipping-delivery|categories)',
        headers: [
          {
            key: 'Cache-Control',
            value: 'public, max-age=3600, stale-while-revalidate=86400', // VW-025: Edge cache for static marketing pages
          },
        ],
      },
      {
        source: '/fonts/:path*',
        headers: [
          {
            key: 'Cache-Control',
            value: 'public, max-age=31536000, immutable',
          },
        ],
      },
    ];
  },
  async redirects() {
    return [
      {
        source: '/orders/:path*',
        destination: '/support',
        permanent: true,
      },
      {
        source: '/orders',
        destination: '/support',
        permanent: true,
      },
      {
        source: '/track-order',
        destination: '/support',
        permanent: true,
      },
      {
        source: '/favorites',
        destination: '/',
        permanent: true,
      },
      {
        source: '/saved',
        destination: '/',
        permanent: true,
      },
      {
        source: '/auth/:path*',
        destination: '/',
        permanent: true,
      },
      {
        source: '/auth',
        destination: '/',
        permanent: true,
      },
      {
        source: '/men/:path*',
        destination: '/categories',
        permanent: true,
      },
      {
        source: '/men',
        destination: '/categories',
        permanent: true,
      },
      {
        source: '/women/:path*',
        destination: '/categories',
        permanent: true,
      },
      {
        source: '/women',
        destination: '/categories',
        permanent: true,
      },
      {
        source: '/kids/:path*',
        destination: '/categories',
        permanent: true,
      },
      {
        source: '/kids',
        destination: '/categories',
        permanent: true,
      },
      {
        source: '/boys/:path*',
        destination: '/categories',
        permanent: true,
      },
      {
        source: '/boys',
        destination: '/categories',
        permanent: true,
      },
      {
        source: '/girls/:path*',
        destination: '/categories',
        permanent: true,
      },
      {
        source: '/girls',
        destination: '/categories',
        permanent: true,
      },
      {
        source: '/blob/:path*',
        destination: '/journal',
        permanent: true,
      },
      {
        source: '/blob',
        destination: '/journal',
        permanent: true,
      },
      {
        source: '/blog/:path*',
        destination: '/journal',
        permanent: true,
      },
      {
        source: '/blog',
        destination: '/journal',
        permanent: true,
      },
      {
        source: '/accessories/:path*',
        destination: '/categories',
        permanent: true,
      },
      {
        source: '/accessories',
        destination: '/categories',
        permanent: true,
      },
      {
        source: '/collections/:path*',
        destination: '/categories',
        permanent: true,
      },
    ];
  },
};

export default nextConfig;
