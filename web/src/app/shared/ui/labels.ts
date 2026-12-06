// implements: RGW-UX-01, RGW-UX-02, RGW-UX-03
import type { ProposalStatus, RejectReason } from '../../core/api/comply-api';
import type { DraftSummary, ProposalFinding } from '../../core/api/generated';

export type DraftState = DraftSummary['state'];
export type FindingCode = ProposalFinding['code'];

/** Words for server states. The server decides every state; these only name them. */
export const PROPOSAL_STATUS_LABELS: Record<ProposalStatus, string> = {
  AI_PROPOSED: 'Awaiting review',
  VERIFIER_FAILED: 'Verifier failed',
  ACCEPTED: 'Accepted',
  REJECTED: 'Rejected',
};

export const DRAFT_STATE_LABELS: Record<DraftState, string> = {
  DRAFT_PARSED: 'Parsed',
  DRAFT_AI_PROPOSED: 'AI proposed',
  VALIDATED: 'Validated',
  HUMAN_APPROVED: 'Approved',
  PUBLISHED: 'Published',
  SUPERSEDED: 'Superseded',
  WITHDRAWN: 'Withdrawn',
  REJECTED: 'Rejected',
};

export const FINDING_LABELS: Record<FindingCode, string> = {
  NOT_ENTAILED: 'The source does not support the rule',
  MISSING_CONDITION: 'A condition in the source is missing',
  LOGIC_ERROR: 'The logic is wrong',
  OVERGENERALIZED: 'The rule is broader than the source',
  CONFLICT: 'The rule conflicts with another unit',
  CITATION_WRONG: 'A citation does not say this',
  SOURCE_STALE: 'The source has changed',
};

/** The reasons the workbench offers, in the spec's order (section 6). The server accepts more; these are the review ones. */
export const REJECT_REASONS: readonly { readonly code: RejectReason; readonly label: string }[] = [
  { code: 'NOT_ENTAILED', label: 'The source does not support this rule' },
  { code: 'CITATION_WRONG', label: 'A citation is wrong' },
  { code: 'LOGIC_ERROR', label: 'The logic is wrong' },
  { code: 'OUT_OF_SCOPE', label: 'Out of scope' },
  { code: 'OTHER', label: 'Other' },
];

const ACTION_LABELS: Record<string, string> = {
  VALIDATE: 'Validate draft',
  APPROVE: 'Approve draft',
  REJECT: 'Reject draft',
  PUBLISH: 'Publish draft',
  ACCEPT_PROPOSAL: 'Accept proposal',
  REJECT_PROPOSAL: 'Reject proposal',
};

/** An action this release does not know is shown as its code. */
export function actionLabel(action: string): string {
  return Object.hasOwn(ACTION_LABELS, action) ? ACTION_LABELS[action] : action;
}

export function rejectReasonLabel(code: string): string {
  return REJECT_REASONS.find((reason) => reason.code === code)?.label ?? code;
}
