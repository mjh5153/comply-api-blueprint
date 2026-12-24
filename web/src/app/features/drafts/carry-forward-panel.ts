// implements: RKG-10
import {
  ChangeDetectionStrategy,
  Component,
  effect,
  inject,
  input,
  output,
  signal,
  untracked,
} from '@angular/core';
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
  /** The operator may decide: catalog reviewer role and a draft the server still accepts decisions on. */
  readonly canDecide = input(false);
  readonly pendingChange = output<number>();
  protected readonly reasons = CARRY_REASONS;
  protected readonly reasonLabel = carryReasonLabel;
  protected readonly chosen = signal<Record<string, CarryReason>>({});

  constructor() {
    effect(() => {
      const draftId = this.draftId();
      untracked(() => {
        this.chosen.set({});
        void this.store.open(draftId);
      });
    });
    effect(() => {
      const view = this.store.view();
      if (view !== null) {
        this.pendingChange.emit(view.pending.length);
      }
    });
  }

  /** A reason belongs to the rule as the operator saw it: a changed base hash starts again. */
  protected key(item: CarryItem): string {
    return `${item.unitLocator}|${item.baseHash}`;
  }

  protected choose(item: CarryItem, event: Event): void {
    const reason = (event.target as HTMLSelectElement).value as CarryReason;
    this.chosen.update((c) => ({ ...c, [this.key(item)]: reason }));
  }

  protected decide(item: CarryItem, decision: CarryChoice): void {
    const reason = this.chosen()[this.key(item)];
    if (this.canDecide() && reason !== undefined) {
      void this.store.decide(item, decision, reason);
    }
  }

  protected json(value: unknown): string {
    return value === null || value === undefined ? 'Not present' : JSON.stringify(value, null, 2);
  }
}
