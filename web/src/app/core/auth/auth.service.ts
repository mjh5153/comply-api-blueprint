// implements: RGW-WEB-02
import { Injectable, computed, inject, signal } from '@angular/core';
import { Router } from '@angular/router';
import { firstValueFrom } from 'rxjs';
import { ComplyApi } from '../api/comply-api';
import type { Me } from '../api/me';
import { IDENTITY_CLIENT } from './identity-client';

/** Who is signed in, as the API sees it. The ID token itself is never held here. */
@Injectable({ providedIn: 'root' })
export class AuthService {
  private readonly identity = inject(IDENTITY_CLIENT);
  private readonly api = inject(ComplyApi);
  private readonly router = inject(Router);
  private readonly current = signal<Me | null>(null);
  private ending: Promise<void> | null = null;

  readonly me = this.current.asReadonly();
  readonly signedIn = computed(() => this.current() !== null);

  /** Signs in, then asks the API who this is; if the API refuses, the Firebase session is ended too. */
  async signIn(email: string, password: string): Promise<void> {
    await this.identity.signIn(email, password);
    try {
      this.current.set(await firstValueFrom(this.api.me()));
    } catch (error) {
      await this.identity.signOut();
      throw error;
    }
  }

  idToken(forceRefresh: boolean): Promise<string | null> {
    return this.identity.idToken(forceRefresh);
  }

  /**
   * Never rejects. The operator is cleared first; if the provider then fails to sign out, nothing is left to clear,
   * because Firebase keeps the session in memory only and a reload ends it.
   */
  async signOut(): Promise<void> {
    this.current.set(null);
    try {
      await this.identity.signOut();
    } catch {
      // Nothing to report: the in-memory session is gone with the page and no token is stored.
    }
  }

  /**
   * Ends the session after the API refused a fresh token, then opens sign-in with the page to come back to. Calls
   * that fail together share one sign-out and one navigation.
   */
  endSession(): Promise<void> {
    if (this.ending === null) {
      const returnUrl = this.router.url;
      this.ending = this.signOut()
        .then(() =>
          returnUrl.startsWith('/sign-in')
            ? undefined
            : this.router.navigate(['/sign-in'], { queryParams: { returnUrl } }),
        )
        .then(
          () => undefined,
          () => undefined,
        )
        .finally(() => {
          this.ending = null;
        });
    }
    return this.ending;
  }
}
