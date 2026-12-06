import { MAX_DEPTH, type PredicateLine, toPredicateLines } from './predicate-view';

function words(line: PredicateLine): string {
  return line.segments.map((segment) => segment.text).join('');
}

describe('toPredicateLines', () => {
  it('RGWUX02 reads every predicate/1 operation', () => {
    const root = toPredicateLines({
      schemaVersion: 'predicate/1',
      root: {
        op: 'all',
        of: [
          { op: 'fact.equals', fact: 'entity.is_covered', value: true },
          { op: 'fact.in', fact: 'entity.kind', values: ['plan', 'provider'] },
          { op: 'fact.exists', fact: 'entity.name' },
          { op: 'fact.atLeast', fact: 'entity.staff_count', min: 15 },
          { op: 'scope.includes', locator: 'ecfr:45/164/C/164.308' },
          { op: 'not', of: { op: 'any', of: [{ op: 'fact.exists', fact: 'entity.waiver' }] } },
          { op: 'exception', locator: 'ecfr:45/164/C/164.308(a)(1)(i)', unless: { op: 'fact.exists', fact: 'entity.plan' } },
        ],
      },
    });
    expect(root.op).toBe('all');
    expect(words(root)).toBe('All of:');
    expect(root.children.map(words)).toEqual([
      'entity.is_covered equals true',
      'entity.kind is one of "plan", "provider"',
      'entity.name is present',
      'entity.staff_count is at least 15',
      'Scope includes ecfr:45/164/C/164.308',
      'Not:',
      'Exception at ecfr:45/164/C/164.308(a)(1)(i), unless:',
    ]);
    expect(words(root.children[5].children[0])).toBe('Any of:');
    expect(words(root.children[6].children[0])).toBe('entity.plan is present');
  });

  it('RGWUX02 marks fact names, values and locators as code', () => {
    const line = toPredicateLines({ root: { op: 'fact.equals', fact: 'entity.kind', value: 'plan' } });
    expect(line.segments).toEqual([
      { text: 'entity.kind', code: true },
      { text: ' equals ', code: false },
      { text: '"plan"', code: true },
    ]);
  });

  it('RGWUX02 points to the raw AST for anything it does not recognise, and never throws', () => {
    for (const predicate of [null, 'text', [], {}, { root: null }, { root: { op: 42 } }]) {
      expect(words(toPredicateLines(predicate))).toBe('Not recognised; see the raw AST.');
    }
    expect(toPredicateLines({ root: { op: 'fact.matches', fact: 'x.y' } })).toEqual({
      op: 'fact.matches',
      segments: [{ text: 'Not recognised; see the raw AST.', code: false }],
      children: [],
    });
    expect(words(toPredicateLines({ root: { op: 'all', of: 'nope' } }))).toBe('Not recognised; see the raw AST.');
  });

  it('RGWUX02 stops at the depth cap instead of recursing without end', () => {
    let node: unknown = { op: 'fact.exists', fact: 'a.b' };
    for (let i = 0; i < MAX_DEPTH + 5; i++) {
      node = { op: 'not', of: node };
    }
    let line = toPredicateLines({ root: node });
    let depth = 0;
    while (line.children.length > 0) {
      line = line.children[0];
      depth++;
    }
    expect(depth).toBe(MAX_DEPTH);
    expect(words(line)).toBe('Nested too deeply to show here; see the raw AST.');
  });
});
