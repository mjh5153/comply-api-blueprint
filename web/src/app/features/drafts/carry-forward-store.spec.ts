// implements: RKG-10
import { HttpErrorResponse } from '@angular/common/http';
import { TestBed } from '@angular/core/testing';
import { Subject, of, throwError } from 'rxjs';
import { ComplyApi } from '../../core/api/comply-api';
import type { CarryForward } from '../../core/api/generated';
import { CarryForwardStore } from './carry-forward-store';

const ITEM = {
  unitLocator: 'nist:ac-1',
  baseRuleId: '11111111-1111-1111-1111-111111111111',
  changeKind: 'UNIT_CHANGED' as const,
  changedLocators: ['nist:ac-1'],
  baseHash: 'sha256:' + 'a'.repeat(64),
  predicate: {},
  oldBody: {},
  newBody: {},
};
const PENDING: CarryForward = {
  counts: {
    accepted: 0,
    carriedIdentical: 0,
    carriedByDecision: 0,
    retired: 0,
    removedWithUnit: 0,
  },
  pending: [ITEM],
  decided: [],
};
const DECIDED: CarryForward = { ...PENDING, pending: [], decided: [ITEM] };

describe('CarryForwardStore', () => {
  function setup(api: Partial<ComplyApi>): CarryForwardStore {
    TestBed.configureTestingModule({
      providers: [CarryForwardStore, { provide: ComplyApi, useValue: api }],
    });
    return TestBed.inject(CarryForwardStore);
  }

  it('RKG10 reads the plan, decides, then reads again', async () => {
    const getCarryForward = vi
      .fn()
      .mockReturnValueOnce(of(PENDING))
      .mockReturnValueOnce(of(DECIDED));
    const decideCarry = vi.fn().mockReturnValue(of({}));
    const store = setup({ getCarryForward, decideCarry });

    await store.open('d1');
    expect(store.view()?.pending.length).toBe(1);
    await store.decide(ITEM, 'KEEP', 'EDITORIAL_ONLY');

    expect(decideCarry).toHaveBeenCalledWith('d1', {
      unitLocator: 'nist:ac-1',
      baseRuleId: ITEM.baseRuleId,
      baseHash: ITEM.baseHash,
      decision: 'KEEP',
      reason: 'EDITORIAL_ONLY',
    });
    expect(store.view()?.pending.length).toBe(0);
  });

  it('RKG10 a 409 reads again and says the rule changed', async () => {
    const getCarryForward = vi.fn().mockReturnValue(of(PENDING));
    const decideCarry = vi
      .fn()
      .mockReturnValue(throwError(() => new HttpErrorResponse({ status: 409 })));
    const store = setup({ getCarryForward, decideCarry });

    await store.open('d1');
    await store.decide(ITEM, 'KEEP', 'OTHER');

    expect(getCarryForward).toHaveBeenCalledTimes(2);
    expect(store.error()?.message).toBe('This item changed since you opened it.');
  });

  it('RKG10 a 422 says the rule changed and reads again', async () => {
    const getCarryForward = vi.fn().mockReturnValue(of(PENDING));
    const decideCarry = vi
      .fn()
      .mockReturnValue(
        throwError(
          () =>
            new HttpErrorResponse({
              status: 422,
              error: { status: 422, code: 'CARRY_NOT_PENDING', title: 'x' },
            }),
        ),
      );
    const store = setup({ getCarryForward, decideCarry });

    await store.open('d1');
    await store.decide(ITEM, 'RETIRE', 'OTHER');

    expect(getCarryForward).toHaveBeenCalledTimes(2);
    expect(store.error()?.message).toBe('This item changed since you opened it.');
    expect(store.busy()).toBe(false);
  });

  it('RKG10 drops the answer for a draft that was superseded and clears busy on open', async () => {
    const first = new Subject<CarryForward>();
    const getCarryForward = vi.fn().mockReturnValueOnce(first).mockReturnValueOnce(of(DECIDED));
    const store = setup({ getCarryForward, decideCarry: vi.fn() });

    const slow = store.open('d1');
    store.busy.set(true);
    await store.open('d2');
    expect(store.busy()).toBe(false);
    first.next(PENDING);
    first.complete();
    await slow;

    expect(store.view()?.pending.length).toBe(0);
  });
});
