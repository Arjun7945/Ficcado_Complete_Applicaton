// =============================================================================
// Ficcado Static Code Guards & Architectural Policy Runner (VW-014)
// Executes AST & source-level pattern verifications decoupled from runtime unit tests.
// =============================================================================

import { spawnSync } from 'node:child_process';
import path from 'node:path';
import fs from 'node:fs';
import { fileURLToPath } from 'node:url';

const __filename = fileURLToPath(import.meta.url);
const __dirname = path.dirname(__filename);
const guardsDir = path.join(__dirname, 'static-guards');

console.log('====================================================');
console.log('🛡️  Ficcado Static Code Guards & Architectural Policies');
console.log('====================================================');

const guardFiles = fs.readdirSync(guardsDir).filter(f => f.endsWith('.test.mjs') || f.endsWith('.mjs'));

let totalPassed = 0;
let totalFailed = 0;

for (const file of guardFiles) {
  const filePath = path.join(guardsDir, file);
  process.stdout.write(`• Running ${file}... `);
  const result = spawnSync(process.execPath, ['--test', filePath], {
    cwd: path.resolve(__dirname, '..'),
    encoding: 'utf8',
    env: process.env,
  });

  if (result.status === 0) {
    console.log('✓ PASS');
    totalPassed++;
  } else {
    console.log('✗ FAIL');
    console.error(result.stderr || result.stdout);
    totalFailed++;
  }
}

console.log('====================================================');
console.log(`Results: ${totalPassed} suites passed, ${totalFailed} suites failed.`);
console.log('====================================================');

if (totalFailed > 0) {
  process.exit(1);
}

