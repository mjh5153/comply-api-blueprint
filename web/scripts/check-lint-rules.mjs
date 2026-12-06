// implements: RGW-WEB-01
// Proves the raw-HTML lint rules fire: each line of lint-fixtures marked "unsafe:" must get exactly one
// no-restricted-syntax error, and no other line may get one. The fixtures are outside ng lint's file patterns.
import { readFileSync } from 'node:fs';
import { ESLint } from 'eslint';

const FIXTURES = ['lint-fixtures/unsafe.ts', 'lint-fixtures/unsafe.html'];
const MESSAGE = 'Render text with interpolation; raw HTML sinks are not allowed in comply-web.';

const expected = FIXTURES.flatMap((file) =>
  readFileSync(file, 'utf8')
    .split('\n')
    .flatMap((line, index) => (line.includes('unsafe:') ? [`${file}:${index + 1}`] : [])),
);
const results = await new ESLint({ ignore: false }).lintFiles(FIXTURES);
const actual = results.flatMap((result) =>
  result.messages
    .filter((m) => m.ruleId === 'no-restricted-syntax' && m.message === MESSAGE)
    .map((m) => `${FIXTURES.find((file) => result.filePath.endsWith(file))}:${m.line}`),
);
const missing = expected.filter((hit) => !actual.includes(hit));
const extra = actual.filter((hit) => !expected.includes(hit));
if (expected.length !== 9 || missing.length > 0 || extra.length > 0 || actual.length !== expected.length) {
  console.error(`Lint rules did not match the fixtures. Missing: ${missing.join(', ') || 'none'}. ` +
    `Unexpected: ${extra.join(', ') || 'none'}. Marked lines: ${expected.length} (want 9).`);
  process.exitCode = 1;
} else {
  console.log('Lint rules reject all 9 raw-HTML sinks in lint-fixtures.');
}
