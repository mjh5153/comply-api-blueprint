// implements: RGW-WEB-02, RKG-10
import { HttpErrorResponse } from '@angular/common/http';
import type { Problem } from '../api/generated';

export type UiErrorKind =
  | 'changed'
  | 'separationOfDuties'
  | 'featureDisabled'
  | 'signedOut'
  | 'forbidden'
  | 'notFound'
  | 'invalid'
  | 'unavailable'
  | 'network';

/** What the operator is told. Never contains server text, tokens or stack traces. */
export interface UiError {
  readonly kind: UiErrorKind;
  readonly message: string;
}

const MESSAGES: Record<UiErrorKind, string> = {
  changed: 'This item changed since you opened it.',
  separationOfDuties: 'A different operator must publish this draft.',
  featureDisabled: 'AI proposals are off in this environment.',
  signedOut: 'Your session ended. Sign in again.',
  forbidden: 'Your account cannot do this.',
  notFound: 'This item no longer exists.',
  invalid: 'The request was not accepted.',
  unavailable: 'The service is unavailable. Try again shortly.',
  network: 'Cannot reach the service. Check your connection.',
};

const BY_CODE: Partial<Record<NonNullable<Problem['code']>, UiErrorKind>> = {
  ILLEGAL_TRANSITION: 'changed',
  CONCURRENT_UPDATE: 'changed',
  PUBLICATION_CONFLICT: 'changed',
  SEPARATION_OF_DUTIES: 'separationOfDuties',
  FEATURE_DISABLED: 'featureDisabled',
  NOT_OPERATOR: 'forbidden',
  MISSING_ROLE: 'forbidden',
  CARRY_BASE_CHANGED: 'changed',
  CARRY_NOT_PENDING: 'changed',
  DRAFT_NOT_FOUND: 'notFound',
  DIFF_NOT_FOUND: 'notFound',
  PROPOSAL_NOT_FOUND: 'notFound',
  INVALID_REQUEST: 'invalid',
  UNAVAILABLE: 'unavailable',
};

/**
 * Maps a failed call to a fixed message. The problem code decides first; an unknown code (an API a release ahead or
 * behind) falls back to the status.
 */
export function toUiError(error: unknown): UiError {
  if (!(error instanceof HttpErrorResponse)) {
    return ui('unavailable');
  }
  const code = problemCode(error.error);
  const byCode =
    code !== undefined && Object.hasOwn(BY_CODE, code) ? BY_CODE[code as NonNullable<Problem['code']>] : undefined;
  return ui(byCode ?? byStatus(error.status));
}

/** The conflict message after the item was reloaded: names the state the server holds now (spec section 6). */
export function changedMessage(now: string): string {
  return `${MESSAGES.changed} It is now ${now}.`;
}

function problemCode(body: unknown): string | undefined {
  if (typeof body !== 'object' || body === null) {
    return undefined;
  }
  const code = (body as Record<string, unknown>)['code'];
  return typeof code === 'string' ? code : undefined;
}

function byStatus(status: number): UiErrorKind {
  if (status === 0) return 'network';
  if (status === 401) return 'signedOut';
  if (status === 403) return 'forbidden';
  if (status === 404) return 'notFound';
  if (status === 409) return 'changed';
  if (status >= 400 && status < 500) return 'invalid';
  return 'unavailable';
}

function ui(kind: UiErrorKind): UiError {
  return { kind, message: MESSAGES[kind] };
}
