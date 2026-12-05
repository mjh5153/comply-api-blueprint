// implements: RGW-WEB-02
import { Injectable, computed, inject, signal } from '@angular/core';
import { firstValueFrom } from 'rxjs';
import { ComplyApi } from '../api/comply-api';
import type { Me } from '../api/me';
import { IDENTITY_CLIENT } from './identity-client';

/** Who is signed in, as the API sees it. The ID token itself is never held here. */
@Injectable({ providedIn: 'root' })
export class AuthService {
  private readonly identity = inject(IDENTITY_CLIENT);
  private readonly api = inject(ComplyApi);
  private readonly current = signal<Me | null>(null);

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

  async signOut(): Promise<void> {
    this.current.set(null);
    await this.identity.signOut();
  }
}
