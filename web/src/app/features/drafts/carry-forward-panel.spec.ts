// implements: RKG-10
import { type ComponentFixture, TestBed } from '@angular/core/testing';
import { of } from 'rxjs';
import { ComplyApi } from '../../core/api/comply-api';
import type { CarryForward } from '../../core/api/generated';
import { CarryForwardPanel } from './carry-forward-panel';

const ITEM = {
  unitLocator: 'nist:ac-1',
  baseRuleId: '11111111-1111-1111-1111-111111111111',
  changeKind: 'UNIT_CHANGED' as const,
  changedLocators: ['nist:ac-1'],
  baseHash: 'sha256:' + 'a'.repeat(64),
  predicate: { all: [] },
  oldBody: { text: 'old wording' },
  newBody: { text: 'new wording' },
};
const COUNTS = {
  accepted: 0,
  carriedIdentical: 0,
  carriedByDecision: 0,
  retired: 0,
  removedWithUnit: 0,
};
const PENDING: CarryForward = { counts: COUNTS, pending: [ITEM], decided: [] };
const DECIDED: CarryForward = {
  counts: { ...COUNTS, carriedByDecision: 1 },
  pending: [],
  decided: [ITEM],
};

describe('CarryForwardPanel', () => {
  let fixture: ComponentFixture<CarryForwardPanel>;
  let decideCarry: ReturnType<typeof vi.fn>;
  let pending: number[];

  async function render(
    canDecide = true,
    reads: CarryForward[] = [PENDING, DECIDED],
  ): Promise<void> {
    decideCarry = vi.fn().mockReturnValue(of({}));
    const getCarryForward = vi.fn();
    reads.forEach((r, i) =>
      i < reads.length - 1
        ? getCarryForward.mockReturnValueOnce(of(r))
        : getCarryForward.mockReturnValue(of(r)),
    );
    TestBed.configureTestingModule({
      providers: [{ provide: ComplyApi, useValue: { getCarryForward, decideCarry } }],
    });
    fixture = TestBed.createComponent(CarryForwardPanel);
    pending = [];
    fixture.componentInstance.pendingChange.subscribe((n: number) => pending.push(n));
    fixture.componentRef.setInput('draftId', 'd1');
    fixture.componentRef.setInput('canDecide', canDecide);
    await fixture.whenStable();
  }

  const root = () => fixture.nativeElement as HTMLElement;
  const keep = () =>
    [...root().querySelectorAll('button')].find((b) => b.textContent?.trim() === 'Keep rule')!;

  it('RKG10 shows the rule, both texts, and keeps Keep disabled until a reason is chosen', async () => {
    await render();
    const text = root().textContent ?? '';
    expect(root().querySelector('h2')?.textContent).toBe('Carry-forward');
    expect(text).toContain('nist:ac-1');
    expect(text).toContain('old wording');
    expect(text).toContain('new wording');
    expect(keep().disabled).toBe(true);
    expect(pending[pending.length - 1]).toBe(1);
  });

  function choose(value: string): void {
    const select = root().querySelector('select')!;
    select.value = value;
    select.dispatchEvent(new Event('change'));
  }

  it('RKG10 shows the changed rule read-only, with no reason or buttons, when the operator cannot decide', async () => {
    await render(false);
    expect(root().textContent).toContain('old wording');
    expect(root().querySelector('select')).toBeNull();
    expect(root().querySelectorAll('button').length).toBe(0);
  });

  it('RKG10 retires a rule with the chosen reason', async () => {
    await render();
    choose('RULE_NO_LONGER_SUPPORTED');
    await fixture.whenStable();
    [...root().querySelectorAll('button')]
      .find((b) => b.textContent?.trim() === 'Retire rule')!
      .click();
    await fixture.whenStable();
    expect(decideCarry).toHaveBeenCalledWith(
      'd1',
      expect.objectContaining({ decision: 'RETIRE', reason: 'RULE_NO_LONGER_SUPPORTED' }),
    );
  });

  it('RKG10 asks for a reason again when the same rule comes back with a new base hash', async () => {
    const changed = { ...PENDING, pending: [{ ...ITEM, baseHash: 'sha256:' + 'b'.repeat(64) }] };
    await render(true, [PENDING, changed]);
    choose('OTHER');
    await fixture.whenStable();
    expect(keep().disabled).toBe(false);
    keep().click();
    await fixture.whenStable();
    expect(decideCarry).toHaveBeenCalledTimes(1);
    expect(keep().disabled).toBe(true);
  });

  it('RKG10 clears the chosen reason when the draft changes', async () => {
    await render(true, [PENDING]);
    choose('OTHER');
    await fixture.whenStable();
    expect(keep().disabled).toBe(false);
    fixture.componentRef.setInput('draftId', 'd2');
    await fixture.whenStable();
    expect(keep().disabled).toBe(true);
  });

  it('RKG10 sends the decision with the chosen reason, then shows the fresh read', async () => {
    await render();
    const select = root().querySelector('select')!;
    select.value = 'EDITORIAL_ONLY';
    select.dispatchEvent(new Event('change'));
    await fixture.whenStable();
    expect(keep().disabled).toBe(false);
    keep().click();
    await fixture.whenStable();

    expect(decideCarry).toHaveBeenCalledWith('d1', {
      unitLocator: 'nist:ac-1',
      baseRuleId: ITEM.baseRuleId,
      baseHash: ITEM.baseHash,
      decision: 'KEEP',
      reason: 'EDITORIAL_ONLY',
    });
    expect(root().textContent).toContain('No rules need a decision.');
    expect(pending[pending.length - 1]).toBe(0);
  });
});
