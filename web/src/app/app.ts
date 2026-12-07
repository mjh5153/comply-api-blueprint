// implements: RGW-WEB-02, RGW-UX-05
import { ChangeDetectionStrategy, Component, Injector, afterNextRender, inject, signal } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { MatButtonModule } from '@angular/material/button';
import { MatToolbarModule } from '@angular/material/toolbar';
import { NavigationEnd, NavigationError, Router, RouterOutlet } from '@angular/router';
import { filter, skip } from 'rxjs';
import { AuthService } from './core/auth/auth.service';
import { RELOAD } from './core/reload';

/** What browsers say when a lazy file named by the old index.html is gone after a deploy. */
const STALE_CHUNK = /dynamically imported module|Importing a module script failed/i;

@Component({
  selector: 'app-root',
  imports: [RouterOutlet, MatToolbarModule, MatButtonModule],
  templateUrl: './app.html',
  styleUrl: './app.scss',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class App {
  protected readonly auth = inject(AuthService);
  private readonly router = inject(Router);
  private readonly injector = inject(Injector);
  private readonly reloadPage = inject(RELOAD);
  /** True once a page could not load because Comply was deployed again since this tab opened. */
  protected readonly updated = signal(false);

  constructor() {
    this.router.events
      .pipe(
        filter((event) => event instanceof NavigationError),
        takeUntilDestroyed(),
      )
      .subscribe((event) => {
        const error: unknown = event.error;
        if (STALE_CHUNK.test(error instanceof Error ? error.message : String(error))) {
          this.updated.set(true);
        }
      });
    // A link that leaves the page takes focus with it, and the keyboard would start again from the top. After each
    // navigation but the first, main takes focus if nothing else holds it; a page that focuses its own heading wins.
    // The first navigation counts whether it ends or fails, so a failed first page does not shift the count.
    this.router.events
      .pipe(
        filter((event) => event instanceof NavigationEnd || event instanceof NavigationError),
        skip(1),
        filter((event) => event instanceof NavigationEnd),
        takeUntilDestroyed(),
      )
      .subscribe(() =>
        afterNextRender(
          () => {
            if (document.activeElement === null || document.activeElement === document.body) {
              document.getElementById('main')?.focus();
            }
          },
          { injector: this.injector },
        ),
      );
  }

  /** The anchor's href resolves against <base href="/">, so following it would reload the page and sign the operator out. */
  skipToMain(event: Event): void {
    event.preventDefault();
    document.getElementById('main')?.focus();
  }

  protected reload(): void {
    this.reloadPage();
  }

  async signOut(): Promise<void> {
    await this.auth.signOut();
    await this.router.navigateByUrl('/sign-in');
  }
}
