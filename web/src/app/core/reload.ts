// implements: RGW-WEB-02
import { DOCUMENT } from '@angular/common';
import { InjectionToken, inject } from '@angular/core';

/** Reloads the page. A token so tests can see the call without reloading the test runner. */
export const RELOAD = new InjectionToken<() => void>('RELOAD', {
  providedIn: 'root',
  factory: () => {
    const doc = inject(DOCUMENT);
    return () => doc.location.reload();
  },
});
