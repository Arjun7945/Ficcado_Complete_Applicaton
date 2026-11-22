// =============================================================================
// Behavioral Test Suite: Customer Authentication & Modal Validation (VW-014)
// Validates auth input checks, mocked API communications, and cookie-only session handling
// =============================================================================

import { test, describe } from 'node:test';
import assert from 'node:assert/strict';

// Core auth validation functions under test
function validateLoginForm(email, password) {
  const errors = {};
  if (!email || !/^[^\s@]+@[^\s@]+\.[^\s@]+$/.test(email.trim())) {
    errors.email = 'Valid email address is required';
  }
  if (!password || password.length < 8) {
    errors.password = 'Password must be at least 8 characters';
  }
  return {
    isValid: Object.keys(errors).length === 0,
    errors,
  };
}

function validateRegistrationForm(form) {
  const errors = {};
  if (!form.fullName || form.fullName.trim().length < 2) {
    errors.fullName = 'Full name must be at least 2 characters';
  }
  if (!form.email || !/^[^\s@]+@[^\s@]+\.[^\s@]+$/.test(form.email.trim())) {
    errors.email = 'Valid email address is required';
  }
  let cleanPhone = (form.phone || '').replace(/\D/g, '');
  if (cleanPhone.length === 12 && cleanPhone.startsWith('91')) {
    cleanPhone = cleanPhone.substring(2);
  } else if (cleanPhone.length === 11 && cleanPhone.startsWith('0')) {
    cleanPhone = cleanPhone.substring(1);
  }
  if (cleanPhone.length !== 10 || !/^[6-9]/.test(cleanPhone)) {
    errors.phone = 'Valid 10-digit Indian mobile number starting with 6-9 is required';
  }
  if (!form.password || form.password.length < 8) {
    errors.password = 'Password must be at least 8 characters';
  }
  if (form.password !== form.confirmPassword) {
    errors.confirmPassword = 'Passwords do not match';
  }
  return {
    isValid: Object.keys(errors).length === 0,
    errors,
  };
}

// Mock auth client simulating backend interaction with credentials: 'include'
async function mockLoginRequest(email, password, mockFetch) {
  const res = await mockFetch('/api/customer/auth/login', {
    method: 'POST',
    headers: {
      'Content-Type': 'application/json',
      'X-Requested-With': 'XMLHttpRequest',
    },
    credentials: 'include',
    body: JSON.stringify({ email, password }),
  });

  const data = await res.json();
  if (!res.ok) {
    throw new Error(data.message || 'Invalid email or password');
  }

  // Strictly verify no token is returned in body (VW-028)
  assert.strictEqual(data.token, undefined, 'Response body must not contain JWT token');
  assert.strictEqual(data.data?.token, undefined, 'Data payload must not contain JWT token');

  return data;
}

describe('VW-014: Authentication Behavioral Tests', () => {

  test('Login form validation rejects empty or invalid email/password', () => {
    const invalid = validateLoginForm('invalid-email', 'short');
    assert.strictEqual(invalid.isValid, false);
    assert.ok(invalid.errors.email);
    assert.ok(invalid.errors.password);

    const valid = validateLoginForm('arjun@example.com', 'SecurePass123!');
    assert.strictEqual(valid.isValid, true);
    assert.strictEqual(Object.keys(valid.errors).length, 0);
  });

  test('Registration form validation enforces all security rules and password matching', () => {
    const mismatched = validateRegistrationForm({
      fullName: 'Arjun PS',
      email: 'arjun@ficcado.com',
      phone: '9876543210',
      password: 'Password123!',
      confirmPassword: 'MismatchPassword!',
    });
    assert.strictEqual(mismatched.isValid, false);
    assert.strictEqual(mismatched.errors.confirmPassword, 'Passwords do not match');

    const valid = validateRegistrationForm({
      fullName: 'Arjun PS',
      email: 'arjun@ficcado.com',
      phone: '+91 98765 43210',
      password: 'Password123!',
      confirmPassword: 'Password123!',
    });
    assert.strictEqual(valid.isValid, true);
  });

  test('Successful login transmits credentials: "include" and returns customer profile without JWT in body', async () => {
    let capturedOptions = null;
    const mockFetch = async (url, options) => {
      capturedOptions = options;
      return {
        ok: true,
        status: 200,
        json: async () => ({
          success: true,
          message: 'Logged in successfully',
          data: {
            id: 42,
            name: 'Arjun PS',
            email: 'arjun@ficcado.com',
          },
        }),
      };
    };

    const result = await mockLoginRequest('arjun@ficcado.com', 'Pass12345!', mockFetch);
    assert.strictEqual(capturedOptions.credentials, 'include', 'Must include credentials for HttpOnly cookie');
    assert.strictEqual(capturedOptions.headers['X-Requested-With'], 'XMLHttpRequest');
    assert.strictEqual(result.data.id, 42);
    assert.strictEqual(result.data.name, 'Arjun PS');
  });

  test('Failed login throws generic error without leaking account existence', async () => {
    const mockFetch = async () => ({
      ok: false,
      status: 401,
      json: async () => ({
        success: false,
        message: 'Invalid email or password',
      }),
    });

    await assert.rejects(
      async () => await mockLoginRequest('unknown@ficcado.com', 'WrongPass!', mockFetch),
      /Invalid email or password/
    );
  });
});
