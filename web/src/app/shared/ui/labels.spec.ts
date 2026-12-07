import {
  actionLabel,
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

  it('RGWUX04 names a verifier finding and shows an unknown one as its code', () => {
    expect(proposalFindingLabel('LOGIC_ERROR')).toBe('The logic is wrong');
    expect(proposalFindingLabel('NEW_FINDING')).toBe('NEW_FINDING');
  });
});
