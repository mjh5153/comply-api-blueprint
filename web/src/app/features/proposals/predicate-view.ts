// implements: RGW-UX-02
/** One run of text in a predicate line; code runs are node, fact and locator names shown exactly as stored. */
export interface Segment {
  readonly text: string;
  readonly code: boolean;
}

/** One node of the readable predicate tree. op is the stored operation name, verbatim. */
export interface PredicateLine {
  readonly op: string;
  readonly segments: readonly Segment[];
  readonly children: readonly PredicateLine[];
}

/** Deeper than predicate/1 documents get in practice; past this the raw AST is the only view. */
export const MAX_DEPTH = 32;

const text = (value: string): Segment => ({ text: value, code: false });
const code = (value: string): Segment => ({ text: value, code: true });

/**
 * Turns a predicate/1 document into lines to display. It never throws: anything it does not recognise becomes a line
 * that points to the raw AST, which always shows the document exactly as stored.
 */
export function toPredicateLines(predicate: unknown): PredicateLine {
  if (!isRecord(predicate) || !('root' in predicate)) {
    return unknownNode('?');
  }
  return toLine(predicate['root'], 0);
}

function toLine(node: unknown, depth: number): PredicateLine {
  if (depth >= MAX_DEPTH) {
    return { op: '…', segments: [text('Nested too deeply to show here; see the raw AST.')], children: [] };
  }
  if (!isRecord(node) || typeof node['op'] !== 'string') {
    return unknownNode('?');
  }
  const op = node['op'];
  const fact = typeof node['fact'] === 'string' ? node['fact'] : '?';
  const locator = typeof node['locator'] === 'string' ? node['locator'] : '?';
  const child = (value: unknown) => toLine(value, depth + 1);
  switch (op) {
    case 'all':
    case 'any':
      return Array.isArray(node['of'])
        ? { op, segments: [text(op === 'all' ? 'All of:' : 'Any of:')], children: node['of'].map(child) }
        : unknownNode(op);
    case 'not':
      return { op, segments: [text('Not:')], children: [child(node['of'])] };
    case 'fact.equals':
      return { op, segments: [code(fact), text(' equals '), code(JSON.stringify(node['value']) ?? '?')], children: [] };
    case 'fact.in':
      return Array.isArray(node['values'])
        ? {
            op,
            segments: [code(fact), text(' is one of '), code(node['values'].map((v) => JSON.stringify(v)).join(', '))],
            children: [],
          }
        : unknownNode(op);
    case 'fact.exists':
      return { op, segments: [code(fact), text(' is present')], children: [] };
    case 'fact.atLeast':
      return { op, segments: [code(fact), text(' is at least '), code(String(node['min']))], children: [] };
    case 'scope.includes':
      return { op, segments: [text('Scope includes '), code(locator)], children: [] };
    case 'exception':
      return { op, segments: [text('Exception at '), code(locator), text(', unless:')], children: [child(node['unless'])] };
    default:
      return unknownNode(op);
  }
}

function unknownNode(op: string): PredicateLine {
  return { op, segments: [text('Not recognised; see the raw AST.')], children: [] };
}

function isRecord(value: unknown): value is Record<string, unknown> {
  return typeof value === 'object' && value !== null && !Array.isArray(value);
}
