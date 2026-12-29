// implements: RGW-UX-01, RGW-UX-02, RGW-UX-03, RGW-UX-04, RGW-UX-07, RKG-10
import type { AcceptReason, CarryReason, ProposalStatus, RejectReason, ValidationFinding } from '../../core/api/comply-api';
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

/** Why a reviewer accepts a proposal: the server's whole list (RGW-API-11), in its order. */
export const ACCEPT_REASONS: readonly { readonly code: AcceptReason; readonly label: string }[] = [
  { code: 'ENTAILED_AS_CITED', label: 'The cited text supports the rule as written' },
  { code: 'VERIFIED_AGAINST_SOURCE', label: 'Checked against the source beyond the cited units' },
  { code: 'MINOR_WORDING_ONLY', label: 'Any wording issue does not change when the rule applies' },
];

/** The reasons the draft page offers for rejecting a whole draft (the server's catalog reasons). */
export const DRAFT_REJECT_REASONS: readonly { readonly code: RejectReason; readonly label: string }[] = [
  { code: 'SOURCE_DEFECT', label: 'The source document is defective' },
  { code: 'PARSER_DEFECT', label: 'The source was parsed wrongly' },
  { code: 'SUPERSEDED_BY_NEWER_DRAFT', label: 'A newer draft replaces this one' },
  { code: 'OUT_OF_SCOPE', label: 'Out of scope' },
  { code: 'OTHER', label: 'Other' },
];

/** Why a draft did not pass validation. The server returns the codes; these only explain them. */
export const VALIDATION_FINDING_LABELS: Record<ValidationFinding, string> = {
  RUN_NOT_SUCCEEDED: 'The normalization run did not succeed',
  UNIT_SCHEMA_INVALID: 'A unit does not match the canonical schema',
  LOCATOR_MISSING: 'A cited or parent unit is missing',
  DUPLICATE_CITATION: 'Two units have the same locator',
  CURRENT_CONFLICT: 'This run is already in the current catalog',
  STALE_DRAFT: 'A newer run of this source is already published',
  PROPOSAL_UNDECIDED: 'Some AI proposals are not decided yet',
  PREDICATE_INVALID: 'An accepted rule has an invalid predicate',
  FACT_UNDEFINED: 'An accepted rule uses a fact the catalog does not define',
  CARRY_DECISION_MISSING: 'A changed rule needs a keep or retire decision',
  RULE_UNIT_AMBIGUOUS: 'More than one rule was accepted for the same unit',
  STALE_COPY: 'This copy no longer matches the crawler text',
  RETIRED_RULE_RESURRECTION: 'A retired rule would come back; accept a new rule for this unit',
};

const ACTION_LABELS: Record<string, string> = {
  VALIDATE: 'Validate draft',
  APPROVE: 'Approve draft',
  REJECT: 'Reject draft',
  PUBLISH: 'Publish draft',
  ACCEPT_PROPOSAL: 'Accept proposal',
  REJECT_PROPOSAL: 'Reject proposal',
};

/** A code this release does not know is shown as itself, never as "undefined". */
function lookup(labels: Readonly<Record<string, string>>, code: string): string {
  return Object.hasOwn(labels, code) ? labels[code] : code;
}

export function actionLabel(action: string): string {
  return lookup(ACTION_LABELS, action);
}

export function draftStateLabel(state: string): string {
  return lookup(DRAFT_STATE_LABELS, state);
}

export function proposalStatusLabel(status: string): string {
  return lookup(PROPOSAL_STATUS_LABELS, status);
}

export function proposalFindingLabel(code: string): string {
  return lookup(FINDING_LABELS, code);
}

export function validationFindingLabel(code: string): string {
  return lookup(VALIDATION_FINDING_LABELS, code);
}

/**
 * The reason column of a decision history. Accept and reject codes do not overlap. An accept recorded before reasons
 * were required (RGW-6) has none, and says so; other actions without a reason show nothing.
 */
export function decisionReasonLabel(action: string, reason: string | null): string {
  if (reason === null) {
    return action === 'ACCEPT_PROPOSAL' ? 'Not recorded' : '';
  }
  return ACCEPT_REASONS.find((option) => option.code === reason)?.label ?? rejectReasonLabel(reason);
}

/** Proposal and draft reasons share codes (OUT_OF_SCOPE, OTHER) with the same meaning, so either list names them. */
export function rejectReasonLabel(code: string): string {
  return [...REJECT_REASONS, ...DRAFT_REJECT_REASONS].find((reason) => reason.code === code)?.label ?? code;
}

export const CARRY_REASONS: readonly CarryReason[] = [
  'EDITORIAL_ONLY',
  'RULE_STILL_ACCURATE',
  'RULE_NO_LONGER_SUPPORTED',
  'AWAITING_NEW_PROPOSAL',
  'OTHER',
];

const CARRY_REASON_LABELS: Record<CarryReason, string> = {
  EDITORIAL_ONLY: 'Only the wording changed',
  RULE_STILL_ACCURATE: 'The rule is still accurate',
  RULE_NO_LONGER_SUPPORTED: 'The text no longer supports the rule',
  AWAITING_NEW_PROPOSAL: 'A new rule will be proposed',
  OTHER: 'Other',
};

export function carryReasonLabel(reason: string): string {
  return lookup(CARRY_REASON_LABELS, reason);
}
