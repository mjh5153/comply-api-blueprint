import { ChangeDetectionStrategy, Component, inject } from '@angular/core';
import { AuthService } from '../../core/auth/auth.service';

@Component({
  selector: 'app-home-page',
  template: `
    <h1>Operator workspace</h1>
    @if (auth.me(); as me) {
      <p>Signed in as {{ me.subjectRef }}.</p>
      <p>Roles: {{ me.roles.length > 0 ? me.roles.join(', ') : 'none' }}</p>
    }
  `,
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class HomePage {
  protected readonly auth = inject(AuthService);
}
