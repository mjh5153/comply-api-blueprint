// implements: RGW-UX-01
import { DestroyRef, inject, signal } from '@angular/core';
import type { Observable, Subscription } from 'rxjs';
import { type UiError, toUiError } from '../../core/errors/ui-error';

export interface Page<T> {
  readonly items: readonly T[];
  readonly nextCursor: string | null;
}

/**
 * A cursor-paged list held in signals, owned by one page. start() replaces the list; more() appends the next page.
 * A newer start() cancels a page still loading, so a quick filter change never mixes two lists. Create it in an
 * injection context (a field initializer); it stops loading when its owner is destroyed.
 */
export class PagedList<T> {
  readonly items = signal<readonly T[]>([]);
  readonly nextCursor = signal<string | null>(null);
  readonly loading = signal(false);
  readonly loaded = signal(false);
  readonly error = signal<UiError | null>(null);
  private pending: Subscription | undefined;

  constructor(private readonly fetch: (cursor: string | undefined) => Observable<Page<T>>) {
    inject(DestroyRef).onDestroy(() => this.pending?.unsubscribe());
  }

  start(): void {
    this.items.set([]);
    this.nextCursor.set(null);
    this.loaded.set(false);
    this.load(undefined);
  }

  more(): void {
    const cursor = this.nextCursor();
    if (cursor !== null && !this.loading()) {
      this.load(cursor);
    }
  }

  private load(cursor: string | undefined): void {
    this.pending?.unsubscribe();
    this.loading.set(true);
    this.error.set(null);
    this.pending = this.fetch(cursor).subscribe({
      next: (page) => {
        this.items.update((items) => [...items, ...page.items]);
        this.nextCursor.set(page.nextCursor);
        this.loaded.set(true);
        this.loading.set(false);
      },
      error: (error: unknown) => {
        this.error.set(toUiError(error));
        this.loading.set(false);
      },
    });
  }
}
