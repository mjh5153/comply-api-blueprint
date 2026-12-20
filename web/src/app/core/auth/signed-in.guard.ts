// implements: RGW-WEB-02
import { inject } from '@angular/core';
import { type CanActivateFn, Router } from '@angular/router';
import { AuthService } from './auth.service';

export const signedInGuard: CanActivateFn = (_route, state) =>
  inject(AuthService).signedIn() || inject(Router).createUrlTree(['/sign-in'], { queryParams: { returnUrl: state.url } });

/**
 * Only same-app paths: "/x" but never "//host" or "/\host", so sign-in cannot redirect off the app. Anything else
 * goes to the drafts list, because "/" is the public landing page.
 */
export function safeReturnUrl(value: string | null): string {
  return value !== null && /^\/(?![/\\])/.test(value) ? value : '/drafts';
}
