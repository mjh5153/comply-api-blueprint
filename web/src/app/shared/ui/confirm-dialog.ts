// implements: RGW-UX-04, RGW-UX-05
import { ChangeDetectionStrategy, Component, inject } from '@angular/core';
import { MatButtonModule } from '@angular/material/button';
import { MAT_DIALOG_DATA, MatDialogModule } from '@angular/material/dialog';

/** The id of the consequence paragraph; the opener points aria-describedby at it so the consequence is announced. */
export const CONFIRM_CONSEQUENCE_ID = 'confirm-consequence';

/** What the dialog says: the item by name, what will happen, and the words on the confirming button. */
export interface ConfirmData {
  readonly title: string;
  readonly consequence: string;
  readonly confirm: string;
}

/**
 * A confirmation step for commands that cannot be undone. Cancel comes first and takes focus, so Enter or Escape
 * never confirms by accident; the dialog closes with true only from the confirming button.
 */
@Component({
  selector: 'app-confirm-dialog',
  imports: [MatButtonModule, MatDialogModule],
  template: `
    <h2 mat-dialog-title>{{ data.title }}</h2>
    <mat-dialog-content>
      <p [id]="consequenceId">{{ data.consequence }}</p>
    </mat-dialog-content>
    <mat-dialog-actions align="end">
      <button mat-button type="button" [mat-dialog-close]="false">Cancel</button>
      <button mat-flat-button type="button" [mat-dialog-close]="true">{{ data.confirm }}</button>
    </mat-dialog-actions>
  `,
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class ConfirmDialog {
  protected readonly consequenceId = CONFIRM_CONSEQUENCE_ID;
  protected readonly data = inject<ConfirmData>(MAT_DIALOG_DATA);
}
