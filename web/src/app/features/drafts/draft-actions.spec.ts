import type { Decision } from '../../core/api/generated';
import type { Me } from '../../core/api/me';
import { draftActions, nextStep } from './draft-actions';

function me(subjectRef: string, ...roles: string[]): Me {
  return { tenantId: 't', subjectRef, roles, tenantStatus: 'ACTIVE' };
}

function approval(subjectRef: string, outcome: Decision['outcome'] = 'SUCCEEDED'): Decision {
  return {
    action: 'APPROVE',
    outcome,
    role: 'CATALOG_REVIEWER',
    subjectRef,
    reason: null,
    findings: [],
    decidedAt: '2026-12-01T00:00:00Z',
  };
}

const REVIEWER = me('reviewer-1', 'CATALOG_REVIEWER');
const PUBLISHER = me('publisher-1', 'CATALOG_PUBLISHER');
const BOTH = me('reviewer-1', 'CATALOG_REVIEWER', 'CATALOG_PUBLISHER');

describe('draftActions', () => {
  it('RGWUX04 offers a reviewer validate, approve and reject only in the states that allow them', () => {
    expect(draftActions('DRAFT_PARSED', REVIEWER, [], 0)).toEqual({
      validate: true,
      approve: false,
      reject: true,
      publish: false,
      notes: [],
    });
    expect(draftActions('DRAFT_AI_PROPOSED', REVIEWER, [], 0)).toEqual({
      validate: true,
      approve: false,
      reject: true,
      publish: false,
      notes: [],
    });
    expect(draftActions('VALIDATED', REVIEWER, [], 0)).toEqual({
      validate: false,
      approve: true,
      reject: true,
      publish: false,
      notes: [],
    });
    expect(draftActions('HUMAN_APPROVED', REVIEWER, [approval('reviewer-1')], 0)).toEqual({
      validate: false,
      approve: false,
      reject: true,
      publish: false,
      notes: ['Publishing needs the catalog publisher role.'],
    });
  });

  it('RGWUX04 offers a publisher only publish, and only once the draft is approved', () => {
    expect(draftActions('VALIDATED', PUBLISHER, [], 0)).toEqual({
      validate: false,
      approve: false,
      reject: false,
      publish: false,
      notes: ['Validating, approving and rejecting a draft need the catalog reviewer role.'],
    });
    expect(draftActions('HUMAN_APPROVED', PUBLISHER, [approval('reviewer-1')], 0)).toEqual({
      validate: false,
      approve: false,
      reject: false,
      publish: true,
      notes: [],
    });
  });

  it('RGWUX04 does not offer publish to the operator who approved the draft, and says why', () => {
    const history = [approval('publisher-1', 'FAILED'), approval('reviewer-1')];
    expect(draftActions('HUMAN_APPROVED', BOTH, history, 0)).toEqual({
      validate: false,
      approve: false,
      reject: true,
      publish: false,
      notes: ['You approved this draft. A different operator must publish it.'],
    });
    expect(draftActions('HUMAN_APPROVED', me('publisher-1', 'CATALOG_PUBLISHER'), history, 0).publish).toBe(true);
  });

  it('RGWUX04 offers nothing on a closed draft or without a session', () => {
    for (const state of ['PUBLISHED', 'SUPERSEDED', 'WITHDRAWN', 'REJECTED', 'ARCHIVED']) {
      expect(draftActions(state, BOTH, [], 0)).toEqual({
        validate: false,
        approve: false,
        reject: false,
        publish: false,
        notes: ['This draft is closed; no command applies to it.'],
      });
    }
    expect(draftActions('VALIDATED', null, [], 0)).toEqual({
      validate: false,
      approve: false,
      reject: false,
      publish: false,
      notes: [],
    });
  });

  it('RGWUX04 shows no command and no role note before the session answers', () => {
    const none = { validate: false, approve: false, reject: false, publish: false, notes: [] };
    expect(draftActions('VALIDATED', null, [], 0)).toEqual(none);
    expect(draftActions('HUMAN_APPROVED', null, [], 0)).toEqual(none);
  });

  it('RGWUX06 does not offer validate while proposals are undecided, and says how many', () => {
    const offered = (undecided: number) => draftActions('DRAFT_AI_PROPOSED', REVIEWER, [], undecided);
    expect(offered(0)).toEqual({ validate: true, approve: false, reject: true, publish: false, notes: [] });
    expect(offered(1)).toEqual({
      validate: false,
      approve: false,
      reject: true,
      publish: false,
      notes: ['Decide the 1 undecided proposal before validating.'],
    });
    expect(offered(2).validate).toBe(false);
    expect(offered(2).notes).toEqual(['Decide the 2 undecided proposals before validating.']);
    // Only a reviewer could validate, so only a reviewer is told what blocks it.
    expect(draftActions('DRAFT_AI_PROPOSED', PUBLISHER, [], 2).notes).toEqual([
      'Validating, approving and rejecting a draft need the catalog reviewer role.',
    ]);
  });
});

describe('nextStep', () => {
  it('RGWUX07 names the next step for every state', () => {
    expect(nextStep('DRAFT_AI_PROPOSED', 1)).toBe('Next: decide 1 proposal');
    expect(nextStep('DRAFT_PARSED', 3)).toBe('Next: decide 3 proposals');
    expect(nextStep('DRAFT_AI_PROPOSED', 0)).toBe('Next: validate');
    expect(nextStep('DRAFT_PARSED', 0)).toBe('Next: validate');
    expect(nextStep('VALIDATED', 0)).toBe('Next: approve (catalog reviewer)');
    expect(nextStep('HUMAN_APPROVED', 0)).toBe('Next: publish (a different operator)');
    expect(nextStep('PUBLISHED', 0)).toBe('Published');
    for (const state of ['SUPERSEDED', 'WITHDRAWN', 'REJECTED', 'ARCHIVED']) {
      expect(nextStep(state, 0)).toBeNull();
    }
  });
});
