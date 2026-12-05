// implements: RGW-WEB-02
import { initializeApp } from 'firebase/app';
import { type Auth, inMemoryPersistence, initializeAuth, signInWithEmailAndPassword, signOut } from 'firebase/auth';
import type { AppConfig } from '../config/app-config';
import type { IdentityClient } from './identity-client';

/**
 * Firebase Auth against the operator tenant. inMemoryPersistence keeps the session and its ID token in this page's
 * memory only, never in localStorage, sessionStorage or IndexedDB; a reload means signing in again. No
 * popupRedirectResolver is passed, so no auth iframe or third-party script is loaded.
 */
export class FirebaseIdentityClient implements IdentityClient {
  private readonly auth: Auth;

  constructor(config: AppConfig) {
    const app = initializeApp({ apiKey: config.firebaseApiKey }, 'comply-web');
    this.auth = initializeAuth(app, { persistence: inMemoryPersistence });
    this.auth.tenantId = config.operatorTenantId;
  }

  async signIn(email: string, password: string): Promise<void> {
    await signInWithEmailAndPassword(this.auth, email, password);
  }

  async idToken(forceRefresh: boolean): Promise<string | null> {
    const user = this.auth.currentUser;
    return user ? user.getIdToken(forceRefresh) : null;
  }

  signOut(): Promise<void> {
    return signOut(this.auth);
  }
}
