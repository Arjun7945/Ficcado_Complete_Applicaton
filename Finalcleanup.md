# finalcleanup.md — Production cleanup, environment files, structure and documentation (FINAL)

**Brand:** Ficcado (double C; single-C spelling must not appear in any file, filename or doc).
**Scope:** three jobs, done by you (the agent), in this order: **A. Cleanup → B. Environment files → C. Structure and documentation → D. Final verification.**
This is the last instruction file. Same working style as `beforenextstep7.md`: a ledger, scripts that decide pass/fail by exit code, raw evidence, no self-scoring words ("complete", "production-ready", "100%"). No commit, no push, no `git add`, no history rewrite. The owner does git.

---

## 0. Rules

- **F1 Nothing is deleted blind.** Every candidate goes into `docs/gates/final/CLEANUP-MANIFEST.md` first (path, size, category, reason, referenced-by result). Deletion happens in two steps: (1) move to a quarantine folder **outside the repo** (`../ficcado-quarantine/<timestamp>/`, same relative paths), (2) run the full verification (§D); only if it passes, purge the quarantine. If verification fails, restore the file that broke it.
- **F2 Backup first.** Before touching anything create a full archive of the working folder (including untracked files, excluding `node_modules`, `target`, `.next`) at `../ficcado-backup-<timestamp>.zip` and print its size and SHA-256. Stop if it cannot be created.
- **F3 Keep real tests.** The owner asked to remove "test case files". Interpret this as **temporary, one-off, verification and evidence scripts**. Do NOT delete the maintained regression suites that protect production behaviour (JUnit/Testcontainers tests under `src/test`, frontend unit/e2e tests that run in `npm test` / the e2e script, the k6 load-test scripts if kept under `tests/load/`). Keep them, but make sure they are organised (§C) and each runs with one documented command. List every test file you keep and every one you remove with the reason.
- **F4 Never touch:** Flyway migrations (applied ones must stay byte-identical), `application*.yaml/properties`, Dockerfiles, compose files, nginx config, `package.json`/`pom.xml` (except removing clearly unused scripts/deps, listed in the manifest), source code that is referenced.
- **F5 Reference check.** Before deleting any file that is not obviously temporary, search the repo (`grep -r` by filename and by path fragment, plus `package.json` scripts, `pom.xml`, compose, CI, Dockerfiles, nginx, docs links). Record the command and the hit count in the manifest. Any hit from live code/config = KEEP.
- **F6 Secrets.** No real secret may be written into any file you create, including the env templates and docs. Real values only exist in the local-only generated file described in §B.4, which must be git-ignored. Redact in all evidence.
- **F7 Hard stop** (write `docs/gates/final/HARD-STOP.md` and wait): the backup cannot be created, a deletion would change an applied migration, a build/test fails twice after restoring, or data in the real host database `ficcado_data` (5432) would be touched.
- **F8 Anti-skip.** Create `docs/gates/final/LEDGER.md` first with one row per check ID (§E). Verdicts are produced by scripts under `scripts/final/` (exit code decides; no hard-coded "PASS"), evidence goes to `docs/gates/final/evidence/<ID>.txt` with the command, `git rev-parse HEAD`, real start time at the top. No row may remain `NOT RUN` at the end. Allowed verdicts: PASS, FAIL, BLOCKED (with the real error), OWNER-ACTION.

---

## A. Cleanup

### A1 Inventory
Generate a full inventory of the repo (tracked **and** untracked, excluding `node_modules`, `target`, `.next`, `.git`): path, size, extension, git status, last-modified, and category. Save as `docs/gates/final/evidence/A1-inventory.txt`.

### A2 Categories to REMOVE (after F1/F5)
1. **Agent instruction and gate files**: `beforenextstep*.md`, `Part*.md`, `approvalOfExecution.md`, `GateW0W1_decision.md`, `VerifyCorrections.md`, `verifyWebsite.md`, `PreProductionAudit.md` (after §C archives its outcome), `AUDIT_DECISIONS_PROMPT.md`, `PART2_AUDIT.md`, anything under `docs/gates/` (except `docs/gates/final/` until the very end), wave/BN/PA reports, `*-FINAL-report.md`, `*_COMPLETION_REPORT*`, `FIX_LOG*`, design-note and correction md files, `attachment.txt`-style files, `agentanswer.md`, `correctionOnDecision.md`, `missedpart2update.md`.
2. **Evidence and raw outputs**: `docs/verify-evidence/**`, `*-raw.txt`, `*-results.json`, k6 output files, screenshots and traces produced by verification runs, harness logs, `*.log`, `*.out`, `*.tmp`, `*.bak`, `*.orig`, `*.rej`, `*.swp`, `.DS_Store`, `Thumbs.db`.
3. **One-off scripts**: `*.mjs`/`*.cjs`/`*.js`/`*.py`/`*.sh`/`*.ps1` that were created only to run a verification, seed an experiment, or print results (anywhere, including repo root, `scripts/`, `frontend/`, `crm/`). Keep scripts that are referenced by `package.json`, compose, Dockerfiles or documented operations (e.g. start/stop, DB backup, migrations helpers).
4. **Scratch and debug**: root-level `*.txt`, `*.json` dumps, `debug*`, `tmp*`, `test-*.json`, copied `.env` variants, duplicated config copies, commented-out dead files, empty folders, unused assets/images, unused fonts, orphan CSS/components detected by static analysis (see A3).
5. **Duplicate/old docs** that are superseded by §C docs.
6. **Secrets or key material** in any file (e.g. `.env.production` with real keys, `crm/docs/issue_found_on_frontend.md` containing a key snippet): remove the file or the snippet. Report path only, never the value.
7. **Build output tracked or untracked** that should be ignored: `target/`, `.next/`, `dist/`, `coverage/`, `playwright-report/`, `test-results/`, `node_modules/` (they must not be in git; ensure `.gitignore` covers them).

### A3 Dead-code and unused-dependency scan (report, then remove only safe items)
- Frontends: `knip` or `depcheck` + `ts-prune` (or equivalent) for unused files/exports/dependencies; ESLint unused-vars.
- Backends: unused classes/imports (compiler warnings, IDE-free tool such as `mvn dependency:analyze`), unused dependencies in `pom.xml`.
- Only remove when the tool and a reference search agree; each removal in the manifest. Re-run build and tests after (§D).

### A4 Git hygiene (read-only checks, edit ignore files only)
- Update `.gitignore` (root and per module) and add `.dockerignore` per Docker context so that env files, build output, logs, test output, evidence, IDE folders and OS files are ignored and not sent into images. Show `git status -s` and `git check-ignore -v` for representative paths.
- Report (do not fix) if the git history contains secrets (owner handles rotation and history).

### A5 Output
`docs/gates/final/CLEANUP-MANIFEST.md` with three tables: REMOVED, KEPT-WITH-REASON (anything borderline), and TESTS (kept/removed). Totals: files and MB removed. A reviewer must be able to understand every decision from the table.

---

## B. Environment files

Goal: the owner can copy-paste into a deployment platform. Names must match what the code reads. **Derive the variable list from the code and config, not from memory**: scan every `application*.yaml/properties` (`${VAR:default}` references), `docker-compose*.yml`, Dockerfiles, nginx templates, `next.config.*`, `process.env.*` / `NEXT_PUBLIC_*` usages, and startup validators (the prod-profile "required secret" checks). Evidence: `B1-variable-inventory.txt` listing each variable, which service reads it, file:line, required/optional, default, and whether it is a secret.

### B1 Layout (create exactly this; adjust only if the code forces it)
```
/.env.example                      # GLOBAL template: every variable for the whole system, grouped, with comments
/infra/env/
    crm.env.example                # CRM backend (Spring Boot)
    website-data.env.example       # Website-Data backend
    payment-gateway.env.example    # Payment-Gateway backend
    gateway.env.example            # NGINX gateway (upstreams, trusted proxy ranges, server_name)
    website-frontend.env.example   # Next.js website (server-side and NEXT_PUBLIC_*)
    crm-frontend.env.example       # Next.js CRM
    infra.env.example              # Postgres, Redis x2, RabbitMQ container credentials
/infra/README-env.md               # how to use the files (short)
```
Each service folder may also contain a one-line pointer file or README line, but the single source is `/infra/env/*.example` plus the global one. Remove any other `.env*` variants (`.env.local`, `.env.production` with real values, copies). **Real `.env` files must never be tracked**; `.gitignore` allows only `*.example`.

### B2 Content rules for every template
- Group with comment headers (Database, Redis, RabbitMQ, Session/Cookie, Internal service auth, JWT, Razorpay, Email/SMS, Storage, URLs/CORS/CSRF origins, Gateway/proxy, Logging, Feature flags).
- For each variable: a one-line comment (what it is, format, where it is used), `REQUIRED`/`OPTIONAL`, and a value that is either a **safe non-secret default** (ports, timeouts: session idle 1800 s / absolute 86400 s, 15 s create-paid-sale timeout, pool sizes, cache TTLs, log level) or a **clearly marked placeholder** such as `CHANGE_ME_<NAME>` for secrets and `https://<your-domain>` for URLs.
- Include the production profile switch (`SPRING_PROFILES_ACTIVE=prod`), cookie `Secure`/domain settings, CORS/CSRF origin allow-list, trusted proxy ranges (placeholder, with the warning that RFC1918 must be narrowed to the real proxy/CDN), `NODE_ENV=production`, Razorpay **live** key placeholders (`RAZORPAY_KEY_ID`, `RAZORPAY_KEY_SECRET`, `RAZORPAY_WEBHOOK_SECRET`), storage (R2) placeholders, SMTP/OTP provider placeholders.
- Public variables (`NEXT_PUBLIC_*`) are clearly labelled **PUBLIC — never put a secret here**.
- The same secret used by two services (internal API key, gateway shared secret, RabbitMQ credentials, DB user per service) must have the **same variable name or an explicit mapping comment** so the owner sets it once. Add a table in `/infra/README-env.md`: variable → services that must share it.

### B3 Global template
`/.env.example` must contain **every** variable from every service in one file, grouped by service, in the exact format `KEY=value` so it can be pasted into a deployment platform's bulk editor (no `export`, no quotes unless required, no inline trailing comments on value lines; comments on their own lines). Add at the top: how to use, which lines are secrets, and which must be filled by the owner (Razorpay live keys, R2, SMTP, domain names).

### B4 Local secret generator (so the owner does not invent passwords)
Create `scripts/generate-env.sh` (and a `.ps1` equivalent for Windows) that: copies the templates, **generates strong random values** for every secret placeholder (DB/Redis/RabbitMQ passwords ≥ 32 chars, JWT secret ≥ 64 chars, gateway/internal keys ≥ 48 chars, hex or base64url, from `openssl rand` / `crypto`), writes the result to a **git-ignored** `./.env.production.generated` (and per-service files under `infra/env/generated/`), prints **no secret to the console**, leaves third-party values (Razorpay, R2, SMTP, domains) as `<<FILL_ME>>`, and refuses to run if the output file already exists unless `--force`. These are new secrets for a fresh rotation, not the ones found in the history. Document in `/infra/README-env.md` that the owner must store them in a password manager / the platform's secret store.

### B5 Wire-up checks (scripts decide)
- **B-CHECK-1:** every variable in the templates is read by code, and every variable read by code (`${...}`, `process.env`) with no default and used in prod is in the templates. Script prints the diff; pass = empty both ways.
- **B-CHECK-2:** with the generated file (placeholders for third-party values replaced by dummy non-empty test values in a throwaway copy), each backend starts under the `prod` profile and health = 200; with one required secret removed it refuses to start.
- **B-CHECK-3:** compose/Dockerfile/`.dockerignore` check proving no real `.env*` is copied into any image (list `docker history`/build context evidence).
- **B-CHECK-4:** secret scan of everything you created: 0 real secret values.

---

## C. Structure and documentation

### C1 Target structure (propose, then apply; keep module internals idiomatic)
Inspect the current tree and move toward this shape. Do not break builds: update compose paths, Dockerfiles, CI, scripts and docs links in the same step, and re-verify (§D).
```
ficcado/
├── README.md                      # what Ficcado is, architecture picture, quick start, links to docs
├── CONTRIBUTING.md               # branch/commit conventions, how to run tests, code style, PR checklist
├── CHANGELOG.md                  # version history (start at 1.0.0 production baseline)
├── LICENSE / SECURITY.md         # if applicable; SECURITY.md = how to report vulnerabilities
├── .env.example  .gitignore  .editorconfig
├── services/                     # (or keep current top-level names if renaming is risky: crm, website, payment-gateway)
│   ├── crm-backend/  crm-frontend/
│   ├── website-data/ website-frontend/
│   └── payment-gateway/
├── gateway/                      # nginx config and templates
├── infra/                        # docker-compose, env templates, backup/restore scripts, monitoring config
├── scripts/                      # only maintained operational scripts (start, stop, generate-env, backup, restore, db-migrate-check)
├── tests/                        # cross-service suites only: e2e (Playwright), load (k6)
└── docs/                         # §C2
```
**If renaming top-level folders would break builds or the owner's workflow, do not rename; instead document the actual layout accurately.** Prefer low risk over cosmetic perfection. The rule is: one purpose per folder, no duplicates, no stray files in the root (root contains only the files listed above plus module folders), consistent naming (kebab-case folders, no spaces, no single-C spelling), no orphan folders.

Inside each service: standard layout (`src/main`, `src/test`, `docs` only if module-specific), a short `README.md` (purpose, port, how to run, how to test, env file, key endpoints, links to central docs). Frontends: `src/app|pages`, `components`, `lib`, `hooks`, `types`, `tests` with consistent conventions; no unused components.

### C2 Documentation (professional, current, written from the real code and config; no invented facts)
Create under `docs/` (each file starts with purpose, audience, last-reviewed date; no placeholders like TODO):
```
docs/
├── README.md                      # index of all docs, reading order for a new developer
├── 01-overview.md                 # product, business domain, users (customer, admin), features end-to-end
├── 02-architecture.md             # services, ports, data stores, request flow, diagrams (Mermaid)
├── 03-ecosystem-and-features.md   # every feature with: user flow, the services/endpoints/tables involved
├── 04-data-model.md               # tables per service, relations, Flyway migration policy, ER diagram (Mermaid)
├── 05-api-reference.md            # every public/internal endpoint: method, path, auth, request/response, errors
├── 06-authentication-and-sessions.md  # Redis sliding session, cookies, CSRF, gateway auth_request, admin login, brute force
├── 07-payments-and-orders.md      # order -> Razorpay -> verify/webhook -> sale, idempotency, outbox -> RabbitMQ -> notifications
├── 08-security.md                 # controls in place, trust boundaries, rate limits, headers/CSP, known residual risks and owner actions
├── 09-configuration.md            # environment variables reference (generated from §B1 inventory), profiles, feature flags
├── 10-deployment.md               # build, images, compose, first deploy, TLS/HSTS, trusted-proxy ranges, migrations, rollback
├── 11-operations-runbook.md       # health checks, logs, monitoring/alerts, backup and restore drill, scaling, common incidents and fixes
├── 12-testing.md                  # test pyramid, how to run each suite, load-test scripts, pass thresholds
├── 13-performance.md              # measured capacity (only what is evidenced), caching layers and real staleness, indexes
├── 14-frontend-guide.md           # both Next.js apps: structure, state/data fetching, browser storage policy, CSP
├── 15-decisions.md                # key decisions (ADR style, short): session 30m/24h, images in DB, server-side cart, 15s timeout, etc.
└── 16-glossary-and-faq.md
```
Rules: facts come from the code/config you inspect; where the system does not do something, say so. Include Mermaid diagrams (architecture, payment sequence, session sequence, ER). Every doc link must resolve (script checks). Keep each doc focused; no copying of agent reports. `docs/09-configuration.md` and `docs/05-api-reference.md` must match the code (script-generated or script-checked: every controller route appears, every env variable appears).

From the previous audit/verification work keep **only**: `docs/08-security.md` (final findings, residual risks, owner actions) and `docs/13-performance.md` (measured numbers with date and conditions). Everything else is deleted per §A.

### C3 Root README quality bar
A new developer must be able to: understand the system in 5 minutes, run it locally with one command sequence, run all tests, and find any topic from the docs index. Include a "Production checklist for the owner" (rotate secrets, set live Razorpay keys, R2, TLS/HSTS, trusted proxy ranges, backups and restore drill, monitoring, change default admin password).

### C4 Consistency passes
- Brand spelling scan: `Ficcado` only; fail on single-C variant in filenames and text.
- One formatting standard: `.editorconfig`, Prettier/ESLint config present and passing for frontends; consistent line endings; no trailing debug logs (`console.log`, `System.out.println`) in production code except deliberate logging.
- Remove commented-out code blocks and unused imports in files you touch.

---

## D. Final verification (after cleanup, env and docs)

Run on the cleaned tree, evidence saved (raw output, not summaries):
1. Backend: `mvnw clean verify` for CRM, Payment-Gateway, Website-Data — `Failures: 0, Errors: 0`, BUILD SUCCESS.
2. Frontends: install from lockfile, `typecheck`, `lint`, `test`, `build` for both — exit 0.
3. Docker: `docker compose build` and `up` of the full stack on the disposable infra; all health endpoints 200 (Payment-Gateway `/actuator/health` must be 200).
4. Smoke through the gateway: register → login → catalog → add to cart → checkout (Razorpay stub) → order visible in CRM → logout → replay rejected. Use the maintained Playwright e2e from `tests/e2e`.
5. Short load smoke from `tests/load` (e.g. 50 users, 60 s) meeting the thresholds documented in `docs/12-testing.md`.
6. Prod-profile boot per backend with the generated env (see B-CHECK-2).
7. Secret scan of the whole tree (tracked and untracked): 0 real values; list remaining sensitive paths (no values).
8. Docs checks: all links resolve; every controller route in `05-api-reference.md`; every env variable in `09-configuration.md`; brand-spelling scan.
9. Tree check: `tree -L 3` saved; script verifies the root contains only the allowed entries; no files from the A2 categories remain; `git status -s` summary saved (do not commit).
10. Purge quarantine only if 1–9 pass. Otherwise restore what broke and re-run.

## E. Check IDs for the ledger

`F-A1 inventory`, `F-A2 removal (manifest complete, referenced-by checks)`, `F-A3 dead-code/deps scan`, `F-A4 ignore files`, `F-B1 variable inventory`, `F-B2 templates created`, `F-B3 global template`, `F-B4 generator script`, `F-B5a/b/c/d wire-up checks`, `F-C1 structure`, `F-C2 docs created`, `F-C3 README`, `F-C4 consistency`, `F-D1…D10 verification`.

## F. Deliverables

- Cleaned repository (uncommitted), `../ficcado-backup-<timestamp>.zip` (kept for the owner), quarantine purged only after §D passes.
- `docs/gates/final/LEDGER.md`, `CLEANUP-MANIFEST.md`, `evidence/`, `FINAL-CLEANUP-REPORT.md` generated from the ledger (top line `Failing checks: N`).
- `.env.example`, `infra/env/*.example`, `infra/README-env.md`, `scripts/generate-env.(sh|ps1)`.
- `README.md`, `CONTRIBUTING.md`, `CHANGELOG.md`, `SECURITY.md`, `docs/01…16`.

**Last step (after the owner has read the report):** delete `docs/gates/final/` and `scripts/final/` or move them into the backup archive. Then **STOP**: no commit, no push. The owner reviews `git status` and commits.

## G. Owner-only list (put at the end of the final report)

Rotate and set real secrets; fill Razorpay live keys, R2, SMTP/OTP provider, domains; narrow trusted-proxy ranges; TLS/HSTS; change the default CRM admin password; revoke the old Google service-account key; check the git remote's visibility and history for secrets; backups plus a tested restore; monitoring and alerts; Fresh Start DB wipe only after the owner's written GO.