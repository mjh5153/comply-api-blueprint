// implements: RKG-10
import { Injectable, inject, signal } from '@angular/core';
import { firstValueFrom } from 'rxjs';
import { type CarryChoice, type CarryReason, ComplyApi } from '../../core/api/comply-api';
import type { CarryForward, CarryItem } from '../../core/api/generated';
import { type UiError, toUiError } from '../../core/errors/ui-error';

/** The draft page's carry-forward state. Every decision is followed by a fresh read; nothing is shown done early. */
@Injectable()
export class CarryForwardStore {
  private readonly api = inject(ComplyApi);
  private draftId: string | null = null;
  /** Bumped by every open(), so an answer for a superseded draft is dropped. */
  private generation = 0;

  readonly view = signal<CarryForward | null>(null);
  readonly error = signal<UiError | null>(null);
  readonly busy = signal(false);

  async open(draftId: string): Promise<void> {
    const generation = ++this.generation;
    this.draftId = draftId;
    this.view.set(null);
    this.error.set(null);
    this.busy.set(false);
    await this.read(generation, draftId);
  }

  async decide(item: CarryItem, decision: CarryChoice, reason: CarryReason): Promise<void> {
    const draftId = this.draftId;
    const generation = this.generation;
    if (draftId === null || this.busy()) {
      return;
    }
    this.busy.set(true);
    this.error.set(null);
    try {
      await firstValueFrom(
        this.api.decideCarry(draftId, {
          unitLocator: item.unitLocator,
          baseRuleId: item.baseRuleId,
          baseHash: item.baseHash,
          decision,
          reason,
        }),
      );
    } catch (error) {
      if (generation === this.generation) {
        this.error.set(toUiError(error));
      }
    }
    try {
      await this.read(generation, draftId);
    } finally {
      if (generation === this.generation) {
        this.busy.set(false);
      }
    }
  }

  private async read(generation: number, draftId: string): Promise<void> {
    try {
      const view = await firstValueFrom(this.api.getCarryForward(draftId));
      if (generation === this.generation) {
        this.view.set(view);
      }
    } catch (error) {
      if (generation === this.generation) {
        this.error.set(toUiError(error));
      }
    }
  }
}
