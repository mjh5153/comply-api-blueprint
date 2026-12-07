import type { Decision } from '../../core/api/generated';
import type { Me } from '../../core/api/me';
import { draftActions } from './draft-actions';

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
    expect(draftActions('DRAFT_PARSED', REVIEWER, [])).toEqual({
      validate: true,
      approve: false,
      reject: true,
      publish: false,
      notes: [],
    });
    expect(draftActions('DRAFT_AI_PROPOSED', REVIEWER, [])).toEqual({
      validate: true,
      approve: false,
      reject: true,
      publish: false,
      notes: [],
    });
    expect(draftActions('VALIDATED', REVIEWER, [])).toEqual({
      validate: false,
      approve: true,
      reject: true,
      publish: false,
      notes: [],
    });
    expect(draftActions('HUMAN_APPROVED', REVIEWER, [approval('reviewer-1')])).toEqual({
      validate: false,
      approve: false,
      reject: true,
      publish: false,
      notes: ['Publishing needs the catalog publisher role.'],
    });
  });

  it('RGWUX04 offers a publisher only publish, and only once the draft is approved', () => {
    expect(draftActions('VALIDATED', PUBLISHER, [])).toEqual({
      validate: false,
      approve: false,
      reject: false,
      publish: false,
      notes: ['Validating, approving and rejecting a draft need the catalog reviewer role.'],
    });
    expect(draftActions('HUMAN_APPROVED', PUBLISHER, [approval('reviewer-1')])).toEqual({
      validate: false,
      approve: false,
      reject: false,
      publish: true,
      notes: [],
    });
  });

  it('RGWUX04 does not offer publish to the operator who approved the draft, and says why', () => {
    const history = [approval('publisher-1', 'FAILED'), approval('reviewer-1')];
    expect(draftActions('HUMAN_APPROVED', BOTH, history)).toEqual({
      validate: false,
      approve: false,
      reject: true,
      publish: false,
      notes: ['You approved this draft. A different operator must publish it.'],
    });
    expect(draftActions('HUMAN_APPROVED', me('publisher-1', 'CATALOG_PUBLISHER'), history).publish).toBe(true);
  });

  it('RGWUX04 offers nothing on a closed draft or without a session', () => {
    for (const state of ['PUBLISHED', 'SUPERSEDED', 'WITHDRAWN', 'REJECTED', 'ARCHIVED']) {
      expect(draftActions(state, BOTH, [])).toEqual({
        validate: false,
        approve: false,
        reject: false,
        publish: false,
        notes: ['This draft is closed; no command applies to it.'],
      });
    }
    expect(draftActions('VALIDATED', null, [])).toEqual({
      validate: false,
      approve: false,
      reject: false,
      publish: false,
      notes: [],
    });
  });

  it('RGWUX04 shows no command and no role note before the session answers', () => {
    const none = { validate: false, approve: false, reject: false, publish: false, notes: [] };
    expect(draftActions('VALIDATED', null, [])).toEqual(none);
    expect(draftActions('HUMAN_APPROVED', null, [])).toEqual(none);
  });
});
