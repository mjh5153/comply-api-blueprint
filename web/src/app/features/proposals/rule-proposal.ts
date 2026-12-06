// implements: RGW-UX-02
import type { CitedUnit } from '../../core/api/generated';

/** The parts of a rule-proposal/1 document the workbench shows. The server validated the document when it was staged. */
export interface RuleProposalView {
  readonly predicate: unknown;
  readonly requiredFacts: readonly string[];
  readonly ambiguities: readonly string[];
  readonly predicateConfidence: string;
  readonly citationConfidence: string;
}

export function readProposal(document: Record<string, unknown>): RuleProposalView {
  const confidence = record(document['confidence']);
  return {
    predicate: document['predicate'],
    requiredFacts: strings(document['requiredFacts']),
    ambiguities: strings(document['ambiguities']),
    predicateConfidence: typeof confidence['predicate'] === 'string' ? confidence['predicate'] : 'not stated',
    citationConfidence: typeof confidence['citation'] === 'string' ? confidence['citation'] : 'not stated',
  };
}

export interface UnitText {
  readonly heading: string | null;
  /** null when the unit has no text of its own (a control or section heading) or its body is not stored. */
  readonly text: string | null;
}

/**
 * The words of one canonical unit (canonical/1), as the normalizer stored them. eCFR part, subpart and section
 * headings already carry their number ("§ 164.308 Administrative safeguards."); paragraphs carry a designator and
 * sometimes a heading or defined term. NIST units carry an id, sometimes a title, and prose. Every value is shown as
 * plain text, including OSCAL parameter markers.
 */
export function unitText(unit: CitedUnit): UnitText {
  if (unit.body === null) {
    return { heading: null, text: null };
  }
  const body = unit.body;
  const value = (key: string): string | null => {
    const found = body[key];
    return typeof found === 'string' && found.length > 0 ? found : null;
  };
  const join = (...parts: (string | null)[]): string | null => {
    const present = parts.filter((part): part is string => part !== null);
    return present.length > 0 ? present.join(' ') : null;
  };
  if (unit.locator.startsWith('ecfr:')) {
    const designator = value('designator');
    const heading =
      designator !== null
        ? join(designator, value('heading') ?? value('term'))
        : (value('heading') ?? join(numbered('§', value('section')) ?? numbered('Subpart', value('subpart')) ?? numbered('Part', value('part'))));
    return { heading, text: value('text') };
  }
  const heading = join(value('id') ?? value('name'), value('title'));
  return {
    heading: heading !== null && body['withdrawn'] === true ? `${heading} (withdrawn)` : heading,
    text: value('prose') ?? (unit.kind === 'PARAMETER' ? value('label') : null),
  };
}

function numbered(label: string, value: string | null): string | null {
  return value === null ? null : `${label} ${value}`;
}

function strings(value: unknown): readonly string[] {
  return Array.isArray(value) ? value.filter((item): item is string => typeof item === 'string') : [];
}

function record(value: unknown): Record<string, unknown> {
  return typeof value === 'object' && value !== null && !Array.isArray(value) ? (value as Record<string, unknown>) : {};
}
