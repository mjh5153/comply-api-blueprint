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

  readonly view = signal<CarryForward | null>(null);
  readonly error = signal<UiError | null>(null);
  readonly busy = signal(false);

  async open(draftId: string): Promise<void> {
    this.draftId = draftId;
    this.view.set(null);
    this.error.set(null);
    await this.read();
  }

  async decide(item: CarryItem, decision: CarryChoice, reason: CarryReason): Promise<void> {
    const draftId = this.draftId;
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
      this.error.set(toUiError(error));
    }
    await this.read();
    this.busy.set(false);
  }

  private async read(): Promise<void> {
    if (this.draftId === null) {
      return;
    }
    try {
      this.view.set(await firstValueFrom(this.api.getCarryForward(this.draftId)));
    } catch (error) {
      this.error.set(toUiError(error));
    }
  }
}
