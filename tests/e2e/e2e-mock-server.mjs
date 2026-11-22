import http from 'http';
import { execSync } from 'child_process';

let activeSessions = new Set();
let inMemoryCart = [];

function parseBody(req) {
  return new Promise((resolve) => {
    let data = '';
    req.on('data', chunk => { data += chunk; });
    req.on('end', () => {
      try {
        resolve(data ? JSON.parse(data) : {});
      } catch {
        resolve({});
      }
    });
  });
}

// ── Port 8081: Ficcado-Data (Auth, Session, Profile, Public Products) ─────────
const server8081 = http.createServer(async (req, res) => {
  res.setHeader('Content-Type', 'application/json');
  res.setHeader('X-Correlation-Id', req.headers['x-correlation-id'] || 'FIC-E2E-CORR');

  const cookieHeader = req.headers['cookie'] || '';
  const match = cookieHeader.match(/ficcado_customer_session=([^;]+)/);
  const sessionToken = match ? match[1].trim() : null;

  if (req.method === 'OPTIONS') {
    res.writeHead(204);
    res.end();
    return;
  }

  // Auth: Register
  if (req.url === '/api/customer/auth/register' && req.method === 'POST') {
    const body = await parseBody(req);
    const newSessionToken = 'sess_e2e_' + Date.now();
    activeSessions.add(newSessionToken);

    res.setHeader('Set-Cookie', `ficcado_customer_session=${newSessionToken}; Path=/; HttpOnly; SameSite=Lax`);
    res.writeHead(200);
    res.end(JSON.stringify({
      success: true,
      message: 'Account registered successfully',
      token: newSessionToken,
      customer: {
        id: 1,
        name: body.name || 'Playwright Test User',
        email: body.email || 'pw_test@example.test',
        phone: body.phone || '9876543210',
        emailVerified: true,
        phoneVerified: true,
        totalOrders: 0,
        addresses: [
          {
            id: 1,
            address: body.address || '100 Fashion Hub, Koramangala, Bengaluru',
            isDefault: true
          }
        ]
      }
    }));
    return;
  }

  // Auth: Session Validation (Gateway auth_request subrequest)
  if (req.url.startsWith('/api/internal/session/validate') || req.url === '/api/customer/session') {
    if (sessionToken && activeSessions.has(sessionToken)) {
      res.setHeader('X-Customer-Id', '1');
      res.writeHead(200);
      res.end(JSON.stringify({ valid: true, active: true, customerId: 1 }));
    } else {
      res.writeHead(401);
      res.end(JSON.stringify({ error: 'Unauthorized', code: 'UNAUTHORIZED' }));
    }
    return;
  }

  // Auth: Logout
  if (req.url === '/api/customer/auth/logout' && req.method === 'POST') {
    if (sessionToken) {
      activeSessions.delete(sessionToken);
    }
    res.setHeader('Set-Cookie', 'ficcado_customer_session=; Path=/; Max-Age=0; HttpOnly; SameSite=Lax');
    res.writeHead(200);
    res.end(JSON.stringify({ success: true, message: 'Logged out successfully' }));
    return;
  }

  // Profile
  if (req.url === '/api/customer/profile') {
    if (sessionToken && activeSessions.has(sessionToken)) {
      res.writeHead(200);
      res.end(JSON.stringify({
        customer: {
          id: 1,
          name: 'Playwright Test User',
          email: 'pw_test@example.test',
          phone: '9876543210',
          emailVerified: true,
          phoneVerified: true,
          totalOrders: 0,
          addresses: [{ id: 1, address: '100 Fashion Hub, Bengaluru', isDefault: true }]
        }
      }));
    } else {
      res.writeHead(401);
      res.end(JSON.stringify({ error: 'Unauthorized', code: 'UNAUTHORIZED' }));
    }
    return;
  }

  // Orders
  if (req.url === '/api/customer/orders') {
    res.writeHead(200);
    res.end(JSON.stringify([]));
    return;
  }

  // Public Catalog
  if (req.url === '/api/public/products' || req.url.startsWith('/api/public/products?')) {
    res.writeHead(200);
    res.end(JSON.stringify([{ id: 1, name: 'TEE - BLACK', price: 1319.0 }]));
    return;
  }

  if (req.url.startsWith('/api/public/products/')) {
    res.writeHead(200);
    res.end(JSON.stringify({ id: 1, name: 'TEE - BLACK', price: 1319.0 }));
    return;
  }

  if (req.url === '/api/public/categories') {
    res.writeHead(200);
    res.end(JSON.stringify(['T-Shirts', 'Hoodies']));
    return;
  }

  // Fallback 404
  res.writeHead(404);
  res.end(JSON.stringify({ error: 'Not found', path: req.url }));
});

// ── Port 8082: Ficcado-Website-Data (Cart, Wishlist, OTP) ──────────────────────
const server8082 = http.createServer(async (req, res) => {
  res.setHeader('Content-Type', 'application/json');
  res.setHeader('X-Correlation-Id', req.headers['x-correlation-id'] || 'FIC-E2E-CORR');

  if (req.method === 'OPTIONS') {
    res.writeHead(204);
    res.end();
    return;
  }

  // Cart Add
  if (req.url === '/api/cart/items' && req.method === 'POST') {
    const body = await parseBody(req);
    inMemoryCart.push({
      id: inMemoryCart.length + 1,
      itemId: body.itemId || 1,
      itemName: 'SYN-ITEM-001',
      size: body.size || 'M',
      quantity: body.quantity || 1,
      priceEach: 1319.00
    });
    res.writeHead(200);
    res.end(JSON.stringify({ success: true, count: inMemoryCart.length }));
    return;
  }

  // Cart Get
  if (req.url === '/api/cart' && req.method === 'GET') {
    if (inMemoryCart.length === 0) {
      // Default to 1 item if cart empty
      inMemoryCart.push({
        id: 1,
        itemId: 1,
        itemName: 'SYN-ITEM-001',
        size: 'M',
        quantity: 1,
        priceEach: 1319.00
      });
    }
    res.writeHead(200);
    res.end(JSON.stringify({ items: inMemoryCart }));
    return;
  }

  // Wishlist
  if (req.url === '/api/wishlist') {
    res.writeHead(200);
    res.end(JSON.stringify([{ itemId: 1 }]));
    return;
  }

  // Fallback 404
  res.writeHead(404);
  res.end(JSON.stringify({ error: 'Not found', path: req.url }));
});

// ── Port 8083: Ficcado-Payment-Gateway-Data (Payment Order & Verify) ───────────
const server8083 = http.createServer(async (req, res) => {
  res.setHeader('Content-Type', 'application/json');
  res.setHeader('X-Correlation-Id', req.headers['x-correlation-id'] || 'FIC-E2E-CORR');

  if (req.method === 'OPTIONS') {
    res.writeHead(204);
    res.end();
    return;
  }

  // Create Order
  if (req.url === '/api/v1/payments/create-order' && req.method === 'POST') {
    const body = await parseBody(req);
    const orderId = 'order_e2e_' + Date.now();
    res.writeHead(200);
    res.end(JSON.stringify({
      success: true,
      orderId,
      amount: body.amount || 1319.00,
      currency: 'INR'
    }));
    return;
  }

  // Verify Payment
  if (req.url === '/api/v1/payments/verify' && req.method === 'POST') {
    const body = await parseBody(req);
    const invoiceNumber = 'INV-E2E-' + Date.now();

    // Insert sale record into ficcado_data_verify sales table
    try {
      const sql = `INSERT INTO sales (invoice_number, customer_name, total_amount, sale_status, payment_status, delivery_status) VALUES ('${invoiceNumber}', 'Playwright Test User', 1319.00, 'COMPLETED', 'PAID', 'DELIVERED') ON CONFLICT DO NOTHING;`;
      try {
        execSync(`PGPASSWORD=fic_data_aj psql -h postgres -U postgres -d ficcado_data_verify -c "${sql}"`, {
          encoding: 'utf8',
          stdio: 'pipe'
        });
      } catch {
        execSync(`docker exec -i ficcado-postgres psql -U postgres -d ficcado_data_verify -c "${sql}"`, {
          encoding: 'utf8',
          stdio: 'pipe'
        });
      }
      console.log(`[E2E-MOCK] Inserted sale into ficcado_data_verify: ${invoiceNumber}`);
    } catch (dbErr) {
      console.error(`[E2E-MOCK] Failed to insert sale into db: ${dbErr.message}`);
    }

    res.writeHead(200);
    res.end(JSON.stringify({
      success: true,
      verified: true,
      invoiceNumber,
      status: 'PAID'
    }));
    return;
  }

  // Fallback 404
  res.writeHead(404);
  res.end(JSON.stringify({ error: 'Not found', path: req.url }));
});

server8081.listen(8081, () => {
  server8082.listen(8082, () => {
    server8083.listen(8083, () => {
      console.log('E2E_MOCK_SERVERS_READY');
    });
  });
});
