import { HttpErrorResponse } from '@angular/common/http';
import { signInMessage } from './sign-in-page';

describe('signInMessage', () => {
  it('RGWWEB02 never says which part of the sign-in was wrong', () => {
    const generic = 'Sign-in failed. Check your email and password.';
    expect(signInMessage(new Error('auth/invalid-credential'))).toBe(generic);
    expect(signInMessage(new HttpErrorResponse({ status: 401 }))).toBe(generic);
    expect(signInMessage(new HttpErrorResponse({ status: 403 }))).toBe('This account cannot use the operator workspace.');
    expect(signInMessage(new HttpErrorResponse({ status: 0 }))).toBe('Cannot reach the service. Check your connection.');
    expect(signInMessage(new HttpErrorResponse({ status: 503 }))).toBe('The service is unavailable. Try again shortly.');
  });
});
