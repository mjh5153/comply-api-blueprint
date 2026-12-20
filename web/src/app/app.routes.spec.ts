import { signal } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { provideRouter, Router } from '@angular/router';
import { RouterTestingHarness } from '@angular/router/testing';
import { routes } from './app.routes';
import { AuthService } from './core/auth/auth.service';
import { signedInGuard } from './core/auth/signed-in.guard';
import { LandingPage } from './features/landing/landing-page';

describe('routes', () => {
  it('RGWWEB02 the landing page at / is public and every workbench page keeps the guard', () => {
    const landing = routes.find((route) => route.path === '' && route.pathMatch === 'full');
    expect(landing?.component).toBe(LandingPage);
    expect(landing?.canActivate).toBeUndefined();
    const guarded = routes.filter((route) => route.canActivate?.includes(signedInGuard));
    expect(guarded).toHaveLength(1);
    expect(guarded[0].children?.map((child) => child.path)).toEqual([
      'drafts',
      'drafts/:draftId',
      'drafts/:draftId/proposals',
      'drafts/:draftId/proposals/:proposalId',
    ]);
    expect(routes.at(-1)).toEqual({ path: '**', redirectTo: '' });
  });

  it('RGWWEB02 a visitor who is not signed in stays on / and unknown paths come back to it', async () => {
    TestBed.configureTestingModule({
      providers: [provideRouter(routes), { provide: AuthService, useValue: { signedIn: signal(false) } }],
    });
    const harness = await RouterTestingHarness.create();
    await harness.navigateByUrl('/', LandingPage);
    expect(TestBed.inject(Router).url).toBe('/');
    await harness.navigateByUrl('/nowhere', LandingPage);
    expect(TestBed.inject(Router).url).toBe('/');
  });
});
