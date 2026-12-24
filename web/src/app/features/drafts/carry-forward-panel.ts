// implements: RKG-10
import { ChangeDetectionStrategy, Component, effect, inject, input, output, signal } from '@angular/core';
import { MatButtonModule } from '@angular/material/button';
import type { CarryChoice, CarryReason } from '../../core/api/comply-api';
import type { CarryItem } from '../../core/api/generated';
import { CARRY_REASONS, carryReasonLabel } from '../../shared/ui/labels';
import { PredicateTree } from '../proposals/predicate-tree';
import { CarryForwardStore } from './carry-forward-store';

/** Rules whose text changed: the old and new text side by side, and Keep or Retire with a reason (spec §5). */
@Component({
  selector: 'app-carry-forward-panel',
  imports: [MatButtonModule, PredicateTree],
  templateUrl: './carry-forward-panel.html',
  styleUrl: './drafts.scss',
  providers: [CarryForwardStore],
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class CarryForwardPanel {
  protected readonly store = inject(CarryForwardStore);
  readonly draftId = input.required<string>();
  /** Pending decision count after every read, so the draft page can say why Validate will fail. */
  readonly pendingChange = output<number>();
  protected readonly reasons = CARRY_REASONS;
  protected readonly reasonLabel = carryReasonLabel;
  protected readonly chosen = signal<Record<string, CarryReason>>({});

  constructor() {
    effect(() => void this.store.open(this.draftId()));
    effect(() => this.pendingChange.emit(this.store.view()?.pending.length ?? 0));
  }

  protected choose(item: CarryItem, event: Event): void {
    const reason = (event.target as HTMLSelectElement).value as CarryReason;
    this.chosen.update((c) => ({ ...c, [item.unitLocator]: reason }));
  }

  protected decide(item: CarryItem, decision: CarryChoice): void {
    const reason = this.chosen()[item.unitLocator];
    if (reason !== undefined) {
      void this.store.decide(item, decision, reason);
    }
  }

  protected json(value: unknown): string {
    return value === null || value === undefined ? 'Not present' : JSON.stringify(value, null, 2);
  }
}
