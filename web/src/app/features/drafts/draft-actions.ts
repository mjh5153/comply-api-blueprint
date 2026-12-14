// implements: RGW-UX-04, RGW-UX-06, RGW-UX-07
import type { Decision } from '../../core/api/generated';
import type { DraftState } from '../../core/api/comply-api';
import type { Me } from '../../core/api/me';

/** The draft commands this operator may send now, and why any other is not offered. */
export interface DraftActions {
  readonly validate: boolean;
  readonly approve: boolean;
  readonly reject: boolean;
  readonly publish: boolean;
  /** Plain sentences shown beside the commands; empty when nothing needs explaining. */
  readonly notes: readonly string[];
}

const REVIEWER_STATES: readonly DraftState[] = ['DRAFT_PARSED', 'DRAFT_AI_PROPOSED', 'VALIDATED', 'HUMAN_APPROVED'];

/**
 * Mirrors the server's rules only to decide what to offer; the server checks every command again (spec section 6).
 * Reviewer: validate a parsed or AI-proposed draft, approve a validated one, reject any draft not yet published.
 * Publisher: publish an approved draft, unless this operator approved it (separation of duties).
 * Validate is not offered while a proposal is undecided (AI proposed or verifier failed); the server refuses it with
 * PROPOSAL_UNDECIDED anyway (RGW-UX-06).
 * Until /v1/me has answered (me is null) nothing is offered and no role note is shown, because both depend on roles;
 * only the closed-draft note, which depends on the state alone, still appears.
 */
export function draftActions(
  state: string,
  me: Me | null,
  history: readonly Decision[],
  undecided: number,
): DraftActions {
  const roles = me?.roles ?? [];
  const reviewer = roles.includes('CATALOG_REVIEWER');
  const publisher = roles.includes('CATALOG_PUBLISHER');
  const open = (REVIEWER_STATES as readonly string[]).includes(state);
  const approver = lastApprover(history);
  const ownApproval = state === 'HUMAN_APPROVED' && me !== null && approver === me.subjectRef;
  const notes: string[] = [];
  if (!open && state !== 'HUMAN_APPROVED') {
    notes.push('This draft is closed; no command applies to it.');
  }
  if (me !== null && open && state !== 'HUMAN_APPROVED' && !reviewer) {
    notes.push('Validating, approving and rejecting a draft need the catalog reviewer role.');
  }
  if (me !== null && state === 'HUMAN_APPROVED' && !publisher) {
    notes.push('Publishing needs the catalog publisher role.');
  }
  const validatable = state === 'DRAFT_PARSED' || state === 'DRAFT_AI_PROPOSED';
  if (reviewer && validatable && undecided > 0) {
    notes.push(`Decide ${proposals(undecided, 'the')} before validating.`);
  }
  if (ownApproval && publisher) {
    notes.push('You approved this draft. A different operator must publish it.');
  }
  return {
    validate: reviewer && validatable && undecided === 0,
    approve: reviewer && state === 'VALIDATED',
    reject: reviewer && open,
    publish: publisher && state === 'HUMAN_APPROVED' && !ownApproval,
    notes,
  };
}

/**
 * What has to happen next to this draft, whoever does it (RGW-UX-07); null for a closed draft other than a published
 * one. Roles only say who: a reviewer approves, and the approver may not publish.
 */
export function nextStep(state: string, undecided: number): string | null {
  switch (state) {
    case 'DRAFT_PARSED':
    case 'DRAFT_AI_PROPOSED':
      return undecided > 0 ? `Next: decide ${proposals(undecided)}` : 'Next: validate';
    case 'VALIDATED':
      return 'Next: approve (catalog reviewer)';
    case 'HUMAN_APPROVED':
      return 'Next: publish (a different operator)';
    case 'PUBLISHED':
      return 'Published';
    default:
      return null;
  }
}

/** "1 proposal", "2 proposals"; with "the": "the 1 undecided proposal", "the 2 undecided proposals". */
function proposals(count: number, article?: 'the'): string {
  const noun = count === 1 ? 'proposal' : 'proposals';
  return article === undefined ? `${count} ${noun}` : `the ${count} undecided ${noun}`;
}

/** The server compares the publisher with the latest successful approval; history is oldest first. */
function lastApprover(history: readonly Decision[]): string | null {
  for (let i = history.length - 1; i >= 0; i--) {
    const decision = history[i];
    if (decision.action === 'APPROVE' && decision.outcome === 'SUCCEEDED') {
      return decision.subjectRef;
    }
  }
  return null;
}
