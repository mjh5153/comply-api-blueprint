import { HttpClient, provideHttpClient, withInterceptors } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { Router, provideRouter } from '@angular/router';
import { firstValueFrom } from 'rxjs';
import { APP_CONFIG } from '../config/app-config';
import { authInterceptor } from './auth.interceptor';
import { IDENTITY_CLIENT, type IdentityClient } from './identity-client';

const API = 'https://api.example.test';

class FakeIdentity implements IdentityClient {
  readonly requests: boolean[] = [];
  signedOut = false;
  signOutCalls = 0;
  refreshFails = false;
  signOutFails = false;
  signIn = () => Promise.resolve();
  idToken(forceRefresh: boolean): Promise<string | null> {
    this.requests.push(forceRefresh);
    if (forceRefresh && this.refreshFails) {
      return Promise.reject(new Error('auth/user-token-expired'));
    }
    return Promise.resolve(forceRefresh ? 'fresh-token' : 'cached-token');
  }
  signOut(): Promise<void> {
    this.signedOut = true;
    this.signOutCalls += 1;
    return this.signOutFails ? Promise.reject(new Error('auth/network-request-failed')) : Promise.resolve();
  }
}

describe('authInterceptor', () => {
  let identity: FakeIdentity;
  let http: HttpClient;
  let backend: HttpTestingController;

  beforeEach(() => {
    identity = new FakeIdentity();
    TestBed.configureTestingModule({
      providers: [
        provideRouter([]),
        provideHttpClient(withInterceptors([authInterceptor])),
        provideHttpClientTesting(),
        { provide: APP_CONFIG, useValue: { apiOrigin: API, firebaseApiKey: 'fake-api-key', operatorTenantId: 't' } },
        { provide: IDENTITY_CLIENT, useValue: identity },
      ],
    });
    http = TestBed.inject(HttpClient);
    backend = TestBed.inject(HttpTestingController);
  });

  afterEach(() => backend.verify());

  async function flushMicrotasks(): Promise<void> {
    await new Promise((resolve) => setTimeout(resolve));
  }

  it('RGWWEB02 sends the token to the API origin only', async () => {
    const api = firstValueFrom(http.get(`${API}/v1/me`));
    const other = firstValueFrom(http.get('https://elsewhere.example.test/x'));
    await flushMicrotasks();
    const toApi = backend.expectOne(`${API}/v1/me`);
    expect(toApi.request.headers.get('Authorization')).toBe('Bearer cached-token');
    toApi.flush({});
    const toOther = backend.expectOne('https://elsewhere.example.test/x');
    expect(toOther.request.headers.has('Authorization')).toBe(false);
    toOther.flush({});
    await Promise.all([api, other]);
  });

  it('RGWWEB02 sends no token to origins that only look like the API origin', async () => {
    const lookalikes = [`${API}.evil.example.test/x`, 'http://api.example.test/x'];
    const calls = lookalikes.map((url) => firstValueFrom(http.get(url)));
    await flushMicrotasks();
    for (const url of lookalikes) {
      const request = backend.expectOne(url);
      expect(request.request.headers.has('Authorization'), url).toBe(false);
      request.flush({});
    }
    await Promise.all(calls);
  });

  it('RGWWEB02 refreshes once on 401 and retries with the fresh token', async () => {
    const result = firstValueFrom(http.get(`${API}/v1/me`));
    await flushMicrotasks();
    backend.expectOne(`${API}/v1/me`).flush(null, { status: 401, statusText: 'Unauthorized' });
    await flushMicrotasks();
    const retry = backend.expectOne(`${API}/v1/me`);
    expect(retry.request.headers.get('Authorization')).toBe('Bearer fresh-token');
    retry.flush({ ok: true });
    await expect(result).resolves.toEqual({ ok: true });
    expect(identity.requests).toEqual([false, true]);
    expect(identity.signedOut).toBe(false);
  });

  it('RGWWEB02 signs out and opens sign-in after a second 401', async () => {
    const navigate = vi.spyOn(TestBed.inject(Router), 'navigate').mockResolvedValue(true);
    const result = firstValueFrom(http.get(`${API}/v1/me`));
    await flushMicrotasks();
    backend.expectOne(`${API}/v1/me`).flush(null, { status: 401, statusText: 'Unauthorized' });
    await flushMicrotasks();
    backend.expectOne(`${API}/v1/me`).flush(null, { status: 401, statusText: 'Unauthorized' });
    await expect(result).rejects.toMatchObject({ status: 401 });
    await flushMicrotasks();
    expect(identity.requests).toEqual([false, true]);
    expect(identity.signedOut).toBe(true);
    expect(navigate).toHaveBeenCalledWith(['/sign-in'], { queryParams: { returnUrl: '/' } });
  });

  it('RGWWEB02 ends the session when the token refresh itself fails', async () => {
    const navigate = vi.spyOn(TestBed.inject(Router), 'navigate').mockResolvedValue(true);
    identity.refreshFails = true;
    const result = firstValueFrom(http.get(`${API}/v1/me`));
    await flushMicrotasks();
    backend.expectOne(`${API}/v1/me`).flush(null, { status: 401, statusText: 'Unauthorized' });
    await expect(result).rejects.toMatchObject({ status: 401 });
    await flushMicrotasks();
    expect(identity.requests).toEqual([false, true]);
    expect(identity.signOutCalls).toBe(1);
    expect(navigate).toHaveBeenCalledExactlyOnceWith(['/sign-in'], { queryParams: { returnUrl: '/' } });
  });

  it('RGWWEB02 calls that fail together sign out and navigate once', async () => {
    const navigate = vi.spyOn(TestBed.inject(Router), 'navigate').mockResolvedValue(true);
    const results = [firstValueFrom(http.get(`${API}/a`)), firstValueFrom(http.get(`${API}/b`))];
    await flushMicrotasks();
    for (const path of ['/a', '/b']) {
      backend.expectOne(`${API}${path}`).flush(null, { status: 401, statusText: 'Unauthorized' });
    }
    await flushMicrotasks();
    for (const path of ['/a', '/b']) {
      backend.expectOne(`${API}${path}`).flush(null, { status: 401, statusText: 'Unauthorized' });
    }
    for (const result of results) {
      await expect(result).rejects.toMatchObject({ status: 401 });
    }
    await flushMicrotasks();
    expect(identity.signOutCalls).toBe(1);
    expect(navigate).toHaveBeenCalledOnce();
  });

  it('RGWWEB02 still opens sign-in when the provider sign-out fails', async () => {
    const navigate = vi.spyOn(TestBed.inject(Router), 'navigate').mockResolvedValue(true);
    identity.signOutFails = true;
    const result = firstValueFrom(http.get(`${API}/v1/me`));
    await flushMicrotasks();
    backend.expectOne(`${API}/v1/me`).flush(null, { status: 401, statusText: 'Unauthorized' });
    await flushMicrotasks();
    backend.expectOne(`${API}/v1/me`).flush(null, { status: 401, statusText: 'Unauthorized' });
    await expect(result).rejects.toMatchObject({ status: 401 });
    await flushMicrotasks();
    expect(identity.signOutCalls).toBe(1);
    expect(navigate).toHaveBeenCalledExactlyOnceWith(['/sign-in'], { queryParams: { returnUrl: '/' } });
  });

  it('RGWWEB02 passes other errors through without a retry', async () => {
    const result = firstValueFrom(http.get(`${API}/v1/me`));
    await flushMicrotasks();
    backend.expectOne(`${API}/v1/me`).flush(null, { status: 403, statusText: 'Forbidden' });
    await expect(result).rejects.toMatchObject({ status: 403 });
    expect(identity.requests).toEqual([false]);
  });
});
