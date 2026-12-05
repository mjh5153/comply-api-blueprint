// implements: RGW-WEB-02
import { HttpErrorResponse } from '@angular/common/http';
import { ChangeDetectionStrategy, Component, inject, signal } from '@angular/core';
import { NonNullableFormBuilder, ReactiveFormsModule, Validators } from '@angular/forms';
import { MatButtonModule } from '@angular/material/button';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatInputModule } from '@angular/material/input';
import { ActivatedRoute, Router } from '@angular/router';
import { toUiError } from '../errors/ui-error';
import { AuthService } from './auth.service';
import { safeReturnUrl } from './signed-in.guard';

@Component({
  selector: 'app-sign-in-page',
  imports: [ReactiveFormsModule, MatButtonModule, MatFormFieldModule, MatInputModule],
  templateUrl: './sign-in-page.html',
  styleUrl: './sign-in-page.scss',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class SignInPage {
  private readonly auth = inject(AuthService);
  private readonly router = inject(Router);
  private readonly route = inject(ActivatedRoute);

  protected readonly form = inject(NonNullableFormBuilder).group({
    email: ['', [Validators.required, Validators.email]],
    password: ['', Validators.required],
  });
  protected readonly pending = signal(false);
  protected readonly error = signal<string | null>(null);

  async submit(): Promise<void> {
    if (this.form.invalid || this.pending()) {
      return;
    }
    this.pending.set(true);
    this.error.set(null);
    const { email, password } = this.form.getRawValue();
    try {
      await this.auth.signIn(email, password);
      await this.router.navigateByUrl(safeReturnUrl(this.route.snapshot.queryParamMap.get('returnUrl')));
    } catch (failure) {
      this.form.controls.password.reset();
      this.error.set(signInMessage(failure));
    } finally {
      this.pending.set(false);
    }
  }
}

/** Identity errors and API 401s get one generic message, so the page never says which part was wrong. */
export function signInMessage(failure: unknown): string {
  if (!(failure instanceof HttpErrorResponse) || failure.status === 401) {
    return 'Sign-in failed. Check your email and password.';
  }
  if (failure.status === 403) {
    return 'This account cannot use the operator workspace.';
  }
  return toUiError(failure).message;
}
