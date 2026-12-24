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
const COUNTS = { accepted: 0, carriedIdentical: 0, carriedByDecision: 0, retired: 0, removedWithUnit: 0 };
const PENDING: CarryForward = { counts: COUNTS, pending: [ITEM], decided: [] };
const DECIDED: CarryForward = { counts: { ...COUNTS, carriedByDecision: 1 }, pending: [], decided: [ITEM] };

describe('CarryForwardPanel', () => {
  let fixture: ComponentFixture<CarryForwardPanel>;
  let decideCarry: ReturnType<typeof vi.fn>;
  let pending: number[];

  async function render(): Promise<void> {
    decideCarry = vi.fn().mockReturnValue(of({}));
    const getCarryForward = vi.fn().mockReturnValueOnce(of(PENDING)).mockReturnValue(of(DECIDED));
    TestBed.configureTestingModule({
      providers: [{ provide: ComplyApi, useValue: { getCarryForward, decideCarry } }],
    });
    fixture = TestBed.createComponent(CarryForwardPanel);
    pending = [];
    fixture.componentInstance.pendingChange.subscribe((n: number) => pending.push(n));
    fixture.componentRef.setInput('draftId', 'd1');
    await fixture.whenStable();
  }

  const root = () => fixture.nativeElement as HTMLElement;
  const keep = () => [...root().querySelectorAll('button')].find((b) => b.textContent?.trim() === 'Keep rule')!;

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
