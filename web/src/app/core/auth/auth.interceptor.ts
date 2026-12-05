// implements: RGW-WEB-02
import { HttpErrorResponse, type HttpInterceptorFn } from '@angular/common/http';
import { inject } from '@angular/core';
import { Router } from '@angular/router';
import { catchError, from, switchMap, throwError } from 'rxjs';
import { APP_CONFIG } from '../config/app-config';
import { AuthService } from './auth.service';

/**
 * Adds the ID token to calls to the API origin only. On a 401 it refreshes the token once and retries; a second 401
 * ends the session and opens sign-in.
 */
export const authInterceptor: HttpInterceptorFn = (request, next) => {
  const apiOrigin = inject(APP_CONFIG).apiOrigin;
  if (!request.url.startsWith(apiOrigin + '/')) {
    return next(request);
  }
  const auth = inject(AuthService);
  const router = inject(Router);
  const send = (forceRefresh: boolean) =>
    from(auth.idToken(forceRefresh)).pipe(
      switchMap((token) =>
        next(token === null ? request : request.clone({ setHeaders: { Authorization: `Bearer ${token}` } })),
      ),
    );
  return send(false).pipe(
    catchError((first: unknown) => {
      if (!isUnauthorized(first)) {
        return throwError(() => first);
      }
      return send(true).pipe(
        catchError((second: unknown) => {
          if (isUnauthorized(second)) {
            const returnUrl = router.url;
            void auth.signOut().then(() =>
              returnUrl.startsWith('/sign-in')
                ? undefined
                : router.navigate(['/sign-in'], { queryParams: { returnUrl } }),
            );
          }
          return throwError(() => second);
        }),
      );
    }),
  );
};

function isUnauthorized(error: unknown): boolean {
  return error instanceof HttpErrorResponse && error.status === 401;
}
