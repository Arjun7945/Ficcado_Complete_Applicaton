# Security Policy

## 1. Supported Versions

| Version | Supported          |
| ------- | ------------------ |
| 1.0.x   | :white_check_mark: |
| < 1.0   | :x:                |

---

## 2. Reporting a Vulnerability

The Ficcado team takes security seriously. If you discover a security vulnerability or potential threat within the Ficcado codebase, infrastructure, or APIs, please follow our coordinated disclosure policy.

### 2.1 How to Report
- **Email**: Send vulnerability reports directly to `security@ficcado.com`.
- **Subject**: `[SECURITY VULNERABILITY] <Component/Service Name> - <Brief Description>`
- **Content**:
  - Detailed description of the vulnerability.
  - Step-by-step instructions or proof-of-concept script to reproduce the issue.
  - Potential impact and affected endpoints or components.
  - Any suggested remediation or patches.

> [!CAUTION]
> **Do not submit public GitHub issues, discussions, or pull requests for security vulnerabilities.**

### 2.2 Response Process
1. **Initial Acknowledgment**: You will receive an acknowledgment of your report within 48 hours.
2. **Investigation & Triage**: Our security team will validate and triage the issue within 5 business days.
3. **Remediation & Patching**: A security fix will be prepared in an isolated environment and tested against our regression test suites.
4. **Public Disclosure**: Once the patch is deployed and verified, a security advisory will be published with credit to the reporter (unless anonymity is requested).

---

## 3. Security Architecture Highlights

- **Backend-Only Cryptography**: All password hashing (BCrypt), HMAC signing, and session token generations occur exclusively within Spring Boot backend services.
- **Ambient Cookie Isolation**: Customer sessions use HttpOnly, Secure, SameSite=Lax cookies. JavaScript code running in the browser has zero access to raw JWTs or session tokens.
- **Microservice Boundary**: Direct access to internal microservice ports (8081, 8082, 8083) without the valid `X-Gateway-Secret` header is permanently rejected with HTTP 401.
- **PII Protection**: Customer emails, phone numbers, and physical addresses are automatically masked in server log outputs via dedicated logback converters.
