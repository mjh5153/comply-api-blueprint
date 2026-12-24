import { HttpErrorResponse } from '@angular/common/http';
import { changedMessage, toUiError } from './ui-error';

function failure(status: number, body: unknown = null): HttpErrorResponse {
  return new HttpErrorResponse({ status, error: body });
}

describe('toUiError', () => {
  it('RKG10 maps the carry conflict codes to the changed message, 422 included', () => {
    expect(toUiError(failure(409, { status: 409, code: 'CARRY_BASE_CHANGED' })).kind).toBe('changed');
    expect(toUiError(failure(422, { status: 422, code: 'CARRY_NOT_PENDING' })).kind).toBe('changed');
  });

  it('RGWWEB02 maps each conflict code to the changed message', () => {
    for (const code of ['ILLEGAL_TRANSITION', 'CONCURRENT_UPDATE', 'PUBLICATION_CONFLICT']) {
      expect(toUiError(failure(409, { status: 409, code }))).toEqual({
        kind: 'changed',
        message: 'This item changed since you opened it.',
      });
    }
  });

  it('RGWWEB02 maps separation of duties and feature disabled to the spec messages', () => {
    expect(toUiError(failure(409, { code: 'SEPARATION_OF_DUTIES' })).message).toBe(
      'A different operator must publish this draft.',
    );
    expect(toUiError(failure(404, { code: 'FEATURE_DISABLED' })).message).toBe(
      'AI proposals are off in this environment.',
    );
  });

  it('RGWWEB02 ignores codes that are object prototype keys', () => {
    for (const code of ['constructor', 'toString', '__proto__', 'hasOwnProperty']) {
      expect(toUiError(failure(409, { code }))).toEqual({
        kind: 'changed',
        message: 'This item changed since you opened it.',
      });
    }
  });

  it('RGWWEB02 falls back to the status for unknown codes and never shows server text', () => {
    const mapped = toUiError(failure(503, { code: 'SOMETHING_NEW', detail: 'stack trace here' }));
    expect(mapped).toEqual({ kind: 'unavailable', message: 'The service is unavailable. Try again shortly.' });
    expect(toUiError(failure(0)).kind).toBe('network');
    expect(toUiError(failure(401)).kind).toBe('signedOut');
    expect(toUiError(failure(422)).kind).toBe('invalid');
    expect(toUiError(new Error('boom')).kind).toBe('unavailable');
  });

  it('RGWUX03 names the state the item is in now', () => {
    expect(changedMessage('Accepted (draft: Validated)')).toBe(
      'This item changed since you opened it. It is now Accepted (draft: Validated).',
    );
  });
});
