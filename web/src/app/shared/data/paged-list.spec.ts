import { HttpErrorResponse } from '@angular/common/http';
import { Injector, runInInjectionContext } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { Subject } from 'rxjs';
import { type Page, PagedList } from './paged-list';

describe('PagedList', () => {
  function create(pages: Map<string, Subject<Page<string>>>): PagedList<string> {
    return runInInjectionContext(TestBed.inject(Injector), () => {
      return new PagedList<string>((cursor) => {
        const page = new Subject<Page<string>>();
        pages.set(cursor ?? 'first', page);
        return page;
      });
    });
  }

  it('RGWUX01 appends the next page and stops when there is no cursor', () => {
    const pages = new Map<string, Subject<Page<string>>>();
    const list = create(pages);
    list.start();
    expect(list.loading()).toBe(true);
    pages.get('first')?.next({ items: ['a', 'b'], nextCursor: 'c2' });
    list.more();
    pages.get('c2')?.next({ items: ['c'], nextCursor: null });

    expect(list.items()).toEqual(['a', 'b', 'c']);
    expect(list.nextCursor()).toBeNull();
    expect(list.loaded()).toBe(true);
    expect(list.loading()).toBe(false);
  });

  it('RGWUX01 drops a page still loading when the list starts again', () => {
    const pages = new Map<string, Subject<Page<string>>>();
    const list = create(pages);
    list.start();
    const stale = pages.get('first');
    list.start();
    stale?.next({ items: ['stale'], nextCursor: null });
    expect(stale?.observed).toBe(false);
    pages.get('first')?.next({ items: ['fresh'], nextCursor: null });

    expect(list.items()).toEqual(['fresh']);
  });

  it('RGWUX01 shows a mapped error and keeps what was loaded', () => {
    const pages = new Map<string, Subject<Page<string>>>();
    const list = create(pages);
    list.start();
    pages.get('first')?.next({ items: ['a'], nextCursor: 'c2' });
    list.more();
    pages.get('c2')?.error(new HttpErrorResponse({ status: 503 }));

    expect(list.items()).toEqual(['a']);
    expect(list.error()?.message).toBe('The service is unavailable. Try again shortly.');
    expect(list.loading()).toBe(false);
  });
});
