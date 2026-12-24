// implements: RKG-10
import { HttpErrorResponse } from '@angular/common/http';
import { TestBed } from '@angular/core/testing';
import { of, throwError } from 'rxjs';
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
  counts: { accepted: 0, carriedIdentical: 0, carriedByDecision: 0, retired: 0, removedWithUnit: 0 },
  pending: [ITEM],
  decided: [],
};
const DECIDED: CarryForward = { ...PENDING, pending: [], decided: [ITEM] };

describe('CarryForwardStore', () => {
  function setup(api: Partial<ComplyApi>): CarryForwardStore {
    TestBed.configureTestingModule({ providers: [CarryForwardStore, { provide: ComplyApi, useValue: api }] });
    return TestBed.inject(CarryForwardStore);
  }

  it('RKG10 reads the plan, decides, then reads again', async () => {
    const getCarryForward = vi.fn().mockReturnValueOnce(of(PENDING)).mockReturnValueOnce(of(DECIDED));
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
    const decideCarry = vi.fn().mockReturnValue(throwError(() => new HttpErrorResponse({ status: 409 })));
    const store = setup({ getCarryForward, decideCarry });

    await store.open('d1');
    await store.decide(ITEM, 'KEEP', 'OTHER');

    expect(getCarryForward).toHaveBeenCalledTimes(2);
    expect(store.error()?.message).toBeTruthy();
  });
});
