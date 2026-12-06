import { Component, signal } from '@angular/core';
import { type ComponentFixture, TestBed } from '@angular/core/testing';
import { Router, provideRouter } from '@angular/router';
import { App } from './app';
import { AuthService } from './core/auth/auth.service';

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
});
