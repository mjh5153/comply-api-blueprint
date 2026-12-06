import { readProposal, unitText } from './rule-proposal';

describe('readProposal', () => {
  it('RGWUX02 reads the facts, ambiguities and both confidences', () => {
    expect(
      readProposal({
        schemaVersion: 'rule-proposal/1',
        predicate: { schemaVersion: 'predicate/1', root: { op: 'fact.exists', fact: 'a.b' } },
        requiredFacts: ['a.b'],
        ambiguities: ['Which plans count is unclear.'],
        confidence: { predicate: 'MEDIUM', citation: 'HIGH' },
      }),
    ).toEqual({
      predicate: { schemaVersion: 'predicate/1', root: { op: 'fact.exists', fact: 'a.b' } },
      requiredFacts: ['a.b'],
      ambiguities: ['Which plans count is unclear.'],
      predicateConfidence: 'MEDIUM',
      citationConfidence: 'HIGH',
    });
  });

  it('RGWUX02 tolerates missing or malformed parts', () => {
    expect(readProposal({ requiredFacts: 'a.b', ambiguities: [1, 'x'], confidence: [] })).toEqual({
      predicate: undefined,
      requiredFacts: [],
      ambiguities: ['x'],
      predicateConfidence: 'not stated',
      citationConfidence: 'not stated',
    });
  });
});

describe('unitText', () => {
  it('RGWUX02 reads eCFR sections, paragraphs and definitions as the normalizer stores them', () => {
    expect(
      unitText({
        locator: 'ecfr:45/164/C/164.308',
        kind: 'SECTION',
        body: { section: '164.308', heading: '§ 164.308 Administrative safeguards.' },
      }),
    ).toEqual({ heading: '§ 164.308 Administrative safeguards.', text: null });
    expect(unitText({ locator: 'ecfr:45/164/C/164.308', kind: 'SECTION', body: { section: '164.308' } })).toEqual({
      heading: '§ 164.308',
      text: null,
    });
    expect(
      unitText({
        locator: 'ecfr:45/164/C/164.308(a)(1)(i)',
        kind: 'REQUIREMENT',
        body: {
          designator: '(i)',
          heading: 'Standard: Security management process.',
          text: 'Standard: Security management process. Implement policies and procedures.',
        },
      }),
    ).toEqual({
      heading: '(i) Standard: Security management process.',
      text: 'Standard: Security management process. Implement policies and procedures.',
    });
    expect(
      unitText({ locator: 'ecfr:45/164/C/164.308(a)(1)', kind: 'REQUIREMENT', body: { designator: '(1)', implicit: true, text: '' } }),
    ).toEqual({ heading: '(1)', text: null });
    expect(
      unitText({
        locator: 'ecfr:45/160/A/160.103(def:Act)',
        kind: 'DEFINITION',
        body: { heading: 'Act', term: 'Act', text: 'Act means the Social Security Act.' },
      }),
    ).toEqual({ heading: 'Act', text: 'Act means the Social Security Act.' });
  });

  it('RGWUX02 reads NIST controls, parts and parameters, and marks withdrawn controls', () => {
    expect(
      unitText({ locator: 'nist:ac-2', kind: 'CONTROL', body: { id: 'ac-2', title: 'Account Management', withdrawn: false } }),
    ).toEqual({ heading: 'ac-2 Account Management', text: null });
    expect(
      unitText({ locator: 'nist:ac-13', kind: 'CONTROL', body: { id: 'ac-13', title: 'Supervision and Review', withdrawn: true } }),
    ).toEqual({ heading: 'ac-13 Supervision and Review (withdrawn)', text: null });
    expect(
      unitText({
        locator: 'nist:ac-1/ac-1_smt.a',
        kind: 'PART',
        body: { id: 'ac-1_smt.a', name: 'item', prose: 'Develop, document, and disseminate to {{ insert: param, ac-1_prm_1 }}:' },
      }),
    ).toEqual({ heading: 'ac-1_smt.a', text: 'Develop, document, and disseminate to {{ insert: param, ac-1_prm_1 }}:' });
    expect(
      unitText({
        locator: 'nist:ac-1/ac-1_prm_1',
        kind: 'PARAMETER',
        body: { id: 'ac-1_prm_1', label: 'organization-defined personnel or roles' },
      }),
    ).toEqual({ heading: 'ac-1_prm_1', text: 'organization-defined personnel or roles' });
  });

  it('RGWUX02 returns nothing for a unit whose body is not stored', () => {
    expect(unitText({ locator: 'nist:ac-2', kind: null, body: null })).toEqual({ heading: null, text: null });
  });
});
