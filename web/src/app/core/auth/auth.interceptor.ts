// implements: RGW-WEB-02
import { HttpErrorResponse, type HttpInterceptorFn, type HttpRequest } from '@angular/common/http';
import { inject } from '@angular/core';
import { catchError, from, switchMap, throwError } from 'rxjs';
import { APP_CONFIG } from '../config/app-config';
import { AuthService } from './auth.service';

/**
 * Adds the ID token to calls to the API origin only. On a 401 it refreshes the token once and retries. A second 401,
 * or a refresh the identity provider refuses, ends the session and opens sign-in; the caller sees the 401.
 */
export const authInterceptor: HttpInterceptorFn = (request, next) => {
  const apiOrigin = inject(APP_CONFIG).apiOrigin;
  if (!request.url.startsWith(apiOrigin + '/')) {
    return next(request);
  }
  const auth = inject(AuthService);
  const withToken = (token: string | null): HttpRequest<unknown> =>
    token === null ? request : request.clone({ setHeaders: { Authorization: `Bearer ${token}` } });
  return from(auth.idToken(false)).pipe(
    switchMap((token) => next(withToken(token))),
    catchError((first: unknown) => {
      if (!isUnauthorized(first)) {
        return throwError(() => first);
      }
      return from(auth.idToken(true)).pipe(
        switchMap((token) => next(withToken(token))),
        catchError((second: unknown) => {
          if (second instanceof HttpErrorResponse && !isUnauthorized(second)) {
            return throwError(() => second);
          }
          void auth.endSession();
          return throwError(() => (isUnauthorized(second) ? second : first));
        }),
      );
    }),
  );
};

function isUnauthorized(error: unknown): boolean {
  return error instanceof HttpErrorResponse && error.status === 401;
}
