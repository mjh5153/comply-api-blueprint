import {
  actionLabel,
  decisionReasonLabel,
  draftStateLabel,
  proposalFindingLabel,
  proposalStatusLabel,
  rejectReasonLabel,
  validationFindingLabel,
} from './labels';

describe('labels', () => {
  it('RGWUX04 names known codes in words', () => {
    expect(draftStateLabel('HUMAN_APPROVED')).toBe('Approved');
    expect(proposalStatusLabel('AI_PROPOSED')).toBe('Awaiting review');
    expect(validationFindingLabel('PROPOSAL_UNDECIDED')).toBe('Some AI proposals are not decided yet');
    expect(validationFindingLabel('STALE_COPY')).toBe('This copy no longer matches the crawler text');
    expect(validationFindingLabel('RETIRED_RULE_RESURRECTION')).toBe(
      'A retired rule would come back; accept a new rule for this unit',
    );
    expect(actionLabel('PUBLISH')).toBe('Publish draft');
  });

  it('RGWUX04 shows a code this release does not know as the code itself', () => {
    expect(draftStateLabel('ARCHIVED')).toBe('ARCHIVED');
    expect(proposalStatusLabel('ESCALATED')).toBe('ESCALATED');
    expect(validationFindingLabel('NEW_CHECK')).toBe('NEW_CHECK');
    expect(actionLabel('toString')).toBe('toString');
    expect(rejectReasonLabel('NEW_REASON')).toBe('NEW_REASON');
  });

  it('RGWUX04 names both proposal and draft reject reasons', () => {
    expect(rejectReasonLabel('NOT_ENTAILED')).toBe('The source does not support this rule');
    expect(rejectReasonLabel('SOURCE_DEFECT')).toBe('The source document is defective');
    expect(rejectReasonLabel('SUPERSEDED_BY_NEWER_DRAFT')).toBe('A newer draft replaces this one');
  });

  it('RGWUX07 names accept and reject reasons in a history, and an accept recorded without one', () => {
    expect(decisionReasonLabel('ACCEPT_PROPOSAL', 'ENTAILED_AS_CITED')).toBe('The cited text supports the rule as written');
    expect(decisionReasonLabel('ACCEPT_PROPOSAL', 'MINOR_WORDING_ONLY')).toBe(
      'Any wording issue does not change when the rule applies',
    );
    expect(decisionReasonLabel('ACCEPT_PROPOSAL', null)).toBe('Not recorded');
    expect(decisionReasonLabel('REJECT_PROPOSAL', 'LOGIC_ERROR')).toBe('The logic is wrong');
    expect(decisionReasonLabel('REJECT', 'SOURCE_DEFECT')).toBe('The source document is defective');
    expect(decisionReasonLabel('APPROVE', null)).toBe('');
    expect(decisionReasonLabel('ACCEPT_PROPOSAL', 'NEW_REASON')).toBe('NEW_REASON');
  });

  it('RGWUX04 names a verifier finding and shows an unknown one as its code', () => {
    expect(proposalFindingLabel('LOGIC_ERROR')).toBe('The logic is wrong');
    expect(proposalFindingLabel('NEW_FINDING')).toBe('NEW_FINDING');
  });
});
