// implements: RGW-WEB-02
import { InjectionToken } from '@angular/core';

/** The sign-in provider, behind an interface so services and the interceptor are tested without Firebase. */
export interface IdentityClient {
  signIn(email: string, password: string): Promise<void>;
  /** The current ID token, or null when nobody is signed in. Never stored by the caller. */
  idToken(forceRefresh: boolean): Promise<string | null>;
  signOut(): Promise<void>;
}

export const IDENTITY_CLIENT = new InjectionToken<IdentityClient>('IDENTITY_CLIENT');
