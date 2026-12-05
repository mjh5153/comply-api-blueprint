// implements: RGW-WEB-01
// Regenerates the API types from admin-catalog.yaml into a temporary folder and fails if they differ from the
// committed src/app/core/api/generated. Fix a failure with `npm run api:generate` and commit the result.
import { mkdtempSync, readFileSync, readdirSync, rmSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { createClient } from '@hey-api/openapi-ts';
import config from '../openapi-ts.config.mjs';

const committed = 'src/app/core/api/generated';
const fresh = mkdtempSync(join(tmpdir(), 'comply-api-check-'));
try {
  await createClient({ ...config, output: fresh, logs: { level: 'silent' } });
  const names = (dir) => readdirSync(dir).sort();
  const expected = names(fresh);
  const actual = names(committed);
  const stale = [...new Set([...expected, ...actual])].filter(
    (name) =>
      !expected.includes(name) ||
      !actual.includes(name) ||
      readFileSync(join(fresh, name), 'utf8') !== readFileSync(join(committed, name), 'utf8'),
  );
  if (stale.length > 0) {
    console.error(`Generated API types are out of date: ${stale.join(', ')}. Run npm run api:generate.`);
    process.exitCode = 1;
  } else {
    console.log('Generated API types match admin-catalog.yaml.');
  }
} finally {
  rmSync(fresh, { recursive: true, force: true });
}
