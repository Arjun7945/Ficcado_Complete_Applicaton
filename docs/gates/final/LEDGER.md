# Final Cleanup Execution Ledger

| ID | Check | Script | Evidence file | Exit code | Verdict | SHA256 | Notes |
| :--- | :--- | :--- | :--- | :--- | :--- | :--- | :--- |
| **F-A1** | inventory | `scripts/final/f-a1-inventory.mjs` | `docs/gates/final/evidence/F-A1.txt` | - | NOT RUN | - | Repo inventory generation |
| **F-A2** | removal (manifest complete, referenced-by checks) | `scripts/final/f-a2-removal.mjs` | `docs/gates/final/evidence/F-A2.txt` | - | NOT RUN | - | Manifest generation, reference checks, quarantine move |
| **F-A3** | dead-code/deps scan | `scripts/final/f-a3-dead-code.mjs` | `docs/gates/final/evidence/F-A3.txt` | - | NOT RUN | - | Dead code & unused dependencies scan |
| **F-A4** | ignore files | `scripts/final/f-a4-ignore-files.mjs` | `docs/gates/final/evidence/F-A4.txt` | - | NOT RUN | - | .gitignore and .dockerignore verification |
| **F-B1** | variable inventory | `scripts/final/f-b1-variable-inventory.mjs` | `docs/gates/final/evidence/F-B1.txt` | - | NOT RUN | - | Variable inventory scan from source code |
| **F-B2** | templates created | `scripts/final/f-b2-templates.mjs` | `docs/gates/final/evidence/F-B2.txt` | - | NOT RUN | - | Service env templates creation & layout |
| **F-B3** | global template | `scripts/final/f-b3-global-template.mjs` | `docs/gates/final/evidence/F-B3.txt` | - | NOT RUN | - | Global .env.example validation |
| **F-B4** | generator script | `scripts/final/f-b4-generator-script.mjs` | `docs/gates/final/evidence/F-B4.txt` | - | NOT RUN | - | Local secret generator scripts (.sh / .ps1) |
| **F-B5a** | wire-up: variable coverage diff | `scripts/final/f-b5a-wireup-diff.mjs` | `docs/gates/final/evidence/F-B5a.txt` | - | NOT RUN | - | Code variables vs env templates diff |
| **F-B5b** | wire-up: prod boot health & secret-missing refusal | `scripts/final/f-b5b-prod-boot-guard.mjs` | `docs/gates/final/evidence/F-B5b.txt` | - | NOT RUN | - | Prod profile startup and secret validation guard |
| **F-B5c** | wire-up: no env in image context | `scripts/final/f-b5c-image-context.mjs` | `docs/gates/final/evidence/F-B5c.txt` | - | NOT RUN | - | Dockerignore & image context env leak check |
| **F-B5d** | wire-up: secret scan 0 real secrets | `scripts/final/f-b5d-secret-scan.mjs` | `docs/gates/final/evidence/F-B5d.txt` | - | NOT RUN | - | Zero real secrets in env templates & created files |
| **F-C1** | structure | `scripts/final/f-c1-structure.mjs` | `docs/gates/final/evidence/F-C1.txt` | - | NOT RUN | - | Directory structure & root hygiene verification |
| **F-C2** | docs created | `scripts/final/f-c2-docs.mjs` | `docs/gates/final/evidence/F-C2.txt` | - | NOT RUN | - | Complete docs/ suite (01-16) validation & link check |
| **F-C3** | README | `scripts/final/f-c3-readme.mjs` | `docs/gates/final/evidence/F-C3.txt` | - | NOT RUN | - | Root README, quick start & owner checklist |
| **F-C4** | consistency | `scripts/final/f-c4-consistency.mjs` | `docs/gates/final/evidence/F-C4.txt` | - | NOT RUN | - | Brand spelling (Ficcado only), formatting, logs |
| **F-D1** | backend build verify | `scripts/final/f-d1-backend-verify.mjs` | `docs/gates/final/evidence/F-D1.txt` | - | NOT RUN | - | mvnw clean verify across all backends |
| **F-D2** | frontend checks & build | `scripts/final/f-d2-frontend-build.mjs` | `docs/gates/final/evidence/F-D2.txt` | - | NOT RUN | - | npm typecheck, lint, test, build for frontends |
| **F-D3** | docker compose full stack health | `scripts/final/f-d3-compose-health.mjs` | `docs/gates/final/evidence/F-D3.txt` | - | NOT RUN | - | Full stack compose up & health checks |
| **F-D4** | smoke through gateway | `scripts/final/f-d4-gateway-smoke.mjs` | `docs/gates/final/evidence/F-D4.txt` | - | NOT RUN | - | End-to-end customer journey via gateway |
| **F-D5** | short load smoke | `scripts/final/f-d5-load-smoke.mjs` | `docs/gates/final/evidence/F-D5.txt` | - | NOT RUN | - | Short load test meeting latency thresholds |
| **F-D6** | prod-profile boot per backend | `scripts/final/f-d6-prod-boot.mjs` | `docs/gates/final/evidence/F-D6.txt` | - | NOT RUN | - | Prod profile boot verification |
| **F-D7** | secret scan whole tree | `scripts/final/f-d7-secret-scan-tree.mjs` | `docs/gates/final/evidence/F-D7.txt` | - | NOT RUN | - | Full tree secret scan (0 real secrets) |
| **F-D8** | docs checks & brand spelling | `scripts/final/f-d8-docs-brand-check.mjs` | `docs/gates/final/evidence/F-D8.txt` | - | NOT RUN | - | Links resolve, API routes & env vars match, brand scan |
| **F-D9** | tree check & root hygiene | `scripts/final/f-d9-tree-check.mjs` | `docs/gates/final/evidence/F-D9.txt` | - | NOT RUN | - | Root allowed files only, tree -L 3 check |
| **F-D10** | quarantine purge | `scripts/final/f-d10-quarantine-purge.mjs` | `docs/gates/final/evidence/F-D10.txt` | - | NOT RUN | - | Purge quarantine only after all verification passes |

