import { signal } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { AuthService } from '../../core/auth/auth.service';
import { API_SPECS, LandingPage, REPO_URL } from './landing-page';

function render(signedIn: boolean): HTMLElement {
  TestBed.configureTestingModule({
    providers: [provideRouter([]), { provide: AuthService, useValue: { signedIn: signal(signedIn) } }],
  });
  const fixture = TestBed.createComponent(LandingPage);
  fixture.detectChanges();
  return fixture.nativeElement as HTMLElement;
}

describe('LandingPage', () => {
  it('RGWWEB02 offers sign-in to a visitor', () => {
    const button = render(false).querySelector<HTMLAnchorElement>('a.primary');
    expect(button?.textContent?.trim()).toBe('Sign in to the workbench');
    expect(button?.getAttribute('href')).toBe('/sign-in');
  });

  it('RGWWEB02 opens the workbench for an operator who is already signed in', () => {
    const button = render(true).querySelector<HTMLAnchorElement>('a.primary');
    expect(button?.textContent?.trim()).toBe('Open workbench');
    expect(button?.getAttribute('href')).toBe('/drafts');
  });

  it('RGWWEB02 links only to the platform branch of the public repository', () => {
    const page = render(false);
    const external = [...page.querySelectorAll<HTMLAnchorElement>('a[href^="http"]')].map((a) => a.href);
    expect(external).toEqual([`${REPO_URL}/tree/platform`, ...API_SPECS.map((spec) => spec.url)]);
    for (const url of external) {
      expect(url.startsWith(`${REPO_URL}/`)).toBe(true);
    }
    expect(API_SPECS.map((spec) => spec.url.split('/').at(-1))).toEqual([
      'admin-catalog.yaml',
      'lifecycle.yaml',
      'scan.yaml',
    ]);
  });

  it('RGWWEB02 shows the architecture and three workbench screens with text alternatives', () => {
    const images = [...render(false).querySelectorAll('img')];
    expect(images.map((image) => image.getAttribute('src'))).toEqual([
      'landing/architecture.svg',
      'landing/drafts.png',
      'landing/proposals.png',
      'landing/review.png',
    ]);
    for (const image of images) {
      expect(image.getAttribute('alt')?.length ?? 0).toBeGreaterThan(20);
    }
  });
});
