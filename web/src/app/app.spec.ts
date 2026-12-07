import { Component, signal } from '@angular/core';
import { type ComponentFixture, TestBed } from '@angular/core/testing';
import { Router, type Routes, provideRouter } from '@angular/router';
import { App } from './app';
import { AuthService } from './core/auth/auth.service';
import { RELOAD } from './core/reload';

@Component({ template: '<button type="button">Stays</button>' })
class Page {}

describe('App', () => {
  let fixture: ComponentFixture<App>;
  let router: Router;

  beforeEach(async () => {
    TestBed.configureTestingModule({
      providers: [
        provideRouter([
          { path: 'one', component: Page },
          { path: 'two', component: Page },
        ]),
        { provide: AuthService, useValue: { me: signal(null) } },
      ],
    });
    router = TestBed.inject(Router);
    fixture = TestBed.createComponent(App);
    document.body.appendChild(fixture.nativeElement);
    await router.navigateByUrl('/one');
    await fixture.whenStable();
  });

  afterEach(() => (fixture.nativeElement as HTMLElement).remove());

  const main = () => (fixture.nativeElement as HTMLElement).querySelector<HTMLElement>('main');

  it('RGWUX05 leaves focus alone on the first page the app opens', () => {
    expect(document.activeElement).not.toBe(main());
  });

  it('RGWUX05 moves focus to main after a navigation that lost it, so the keyboard continues in the new page', async () => {
    (document.activeElement as HTMLElement | null)?.blur();
    await router.navigateByUrl('/two');
    await fixture.whenStable();
    expect(document.activeElement).toBe(main());
  });

  it('RGWUX05 does not take focus from an element that still has it after a navigation', async () => {
    const button = (fixture.nativeElement as HTMLElement).querySelector<HTMLButtonElement>('main button');
    button?.focus();
    await router.navigateByUrl('/one?again=1');
    await fixture.whenStable();
    expect(document.activeElement).toBe(button);
  });

  /** A fresh app whose router knows the given routes; the first navigation is left to the test. */
  function restart(routes: Routes, reload: () => void = () => undefined): void {
    (fixture.nativeElement as HTMLElement).remove();
    TestBed.resetTestingModule();
    TestBed.configureTestingModule({
      providers: [
        provideRouter(routes),
        { provide: AuthService, useValue: { me: signal(null) } },
        { provide: RELOAD, useValue: reload },
      ],
    });
    router = TestBed.inject(Router);
    fixture = TestBed.createComponent(App);
    document.body.appendChild(fixture.nativeElement);
  }

  const alert = () => (fixture.nativeElement as HTMLElement).querySelector<HTMLElement>('[role="alert"]');

  it('RGWWEB02 asks for a reload when a page cannot load because Comply was deployed again', async () => {
    const reload = vi.fn();
    restart(
      [
        { path: 'one', component: Page },
        {
          path: 'gone',
          loadComponent: () =>
            Promise.reject(new TypeError('Failed to fetch dynamically imported module: https://web.test/chunk-A1.js')),
        },
      ],
      reload,
    );
    await router.navigateByUrl('/one');
    await router.navigateByUrl('/gone').catch(() => undefined);
    await fixture.whenStable();
    expect(alert()?.textContent).toContain(
      'Comply was updated since this page was opened. Reload the page to continue. You will need to sign in again.',
    );
    expect(reload).not.toHaveBeenCalled();
    alert()?.querySelector('button')?.click();
    expect(reload).toHaveBeenCalledTimes(1);
  });

  it('RGWWEB02 shows no reload notice when a page fails for another reason', async () => {
    restart([
      { path: 'one', component: Page },
      { path: 'broken', loadComponent: () => Promise.reject(new Error('network down')) },
    ]);
    await router.navigateByUrl('/one');
    await router.navigateByUrl('/broken').catch(() => undefined);
    await fixture.whenStable();
    expect(alert()).toBeNull();
  });

  it('RGWUX05 counts a failed first navigation as the first, so focus still follows the next page', async () => {
    restart([
      { path: 'one', component: Page },
      { path: 'broken', loadComponent: () => Promise.reject(new Error('network down')) },
    ]);
    await router.navigateByUrl('/broken').catch(() => undefined);
    (document.activeElement as HTMLElement | null)?.blur();
    await router.navigateByUrl('/one');
    await fixture.whenStable();
    expect(document.activeElement).toBe(main());
  });
});
