import { TestBed } from '@angular/core/testing';
import { MatDialog } from '@angular/material/dialog';
import { firstValueFrom } from 'rxjs';
import { CONFIRM_CONSEQUENCE_ID, ConfirmDialog, type ConfirmData } from './confirm-dialog';

const DATA: ConfirmData = {
  title: 'Publish the draft of nist-sp-800-53-r5?',
  consequence: 'Publishing cannot be undone.',
  confirm: 'Publish draft',
};

describe('ConfirmDialog', () => {
  async function open() {
    const ref = TestBed.inject(MatDialog).open<ConfirmDialog, ConfirmData, boolean>(ConfirmDialog, {
      data: DATA,
      autoFocus: 'first-tabbable',
      ariaDescribedBy: CONFIRM_CONSEQUENCE_ID,
    });
    await firstValueFrom(ref.afterOpened());
    return ref;
  }

  /** The buttons of the dialog opened last; an earlier one may still be leaving the page. */
  function buttons(): HTMLButtonElement[] {
    const dialogs = document.querySelectorAll('app-confirm-dialog');
    return [...(dialogs[dialogs.length - 1]?.querySelectorAll<HTMLButtonElement>('button') ?? [])];
  }

  afterEach(() => TestBed.inject(MatDialog).closeAll());

  it('RGWUX04 RGWUX05 names the item and the consequence, with Cancel first', async () => {
    await open();
    const dialog = document.querySelector('app-confirm-dialog');
    expect(dialog?.querySelector('h2')?.textContent?.trim()).toBe(DATA.title);
    expect(dialog?.textContent).toContain(DATA.consequence);
    expect(buttons().map((b) => b.textContent?.trim())).toEqual(['Cancel', 'Publish draft']);
  });

  it('RGWUX04 closes with true only from the confirming button', async () => {
    const cancelled = await open();
    const cancelResult = firstValueFrom(cancelled.afterClosed());
    buttons()[0].click();
    expect(await cancelResult).toBe(false);

    const confirmed = await open();
    const confirmResult = firstValueFrom(confirmed.afterClosed());
    buttons()[1].click();
    expect(await confirmResult).toBe(true);
  });

  it('RGWUX05 describes the dialog by the paragraph that holds the consequence', async () => {
    await open();
    const dialogs = document.querySelectorAll('mat-dialog-container');
    const container = dialogs[dialogs.length - 1];
    const described = container.getAttribute('aria-describedby');
    expect(described).toBe(CONFIRM_CONSEQUENCE_ID);
    expect(container.querySelector(`#${described}`)?.textContent?.trim()).toBe(DATA.consequence);
  });
});
