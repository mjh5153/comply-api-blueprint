// implements: RGW-UX-03
import { DatePipe } from '@angular/common';
import { ChangeDetectionStrategy, Component, input } from '@angular/core';
import type { Decision } from '../../core/api/generated';
import { actionLabel, rejectReasonLabel } from './labels';

/** Recorded decisions as the server returned them, oldest first. Times are shown in UTC. */
@Component({
  selector: 'app-decision-history',
  imports: [DatePipe],
  template: `
    @if (decisions().length === 0) {
      <p>No decisions yet.</p>
    } @else {
      <table>
        <caption class="visually-hidden">{{ caption() }}</caption>
        <thead>
          <tr>
            <th scope="col">When (UTC)</th>
            <th scope="col">Action</th>
            <th scope="col">Outcome</th>
            <th scope="col">By</th>
            <th scope="col">Reason</th>
            <th scope="col">Findings</th>
          </tr>
        </thead>
        <tbody>
          @for (decision of decisions(); track $index) {
            <tr>
              <td>{{ decision.decidedAt | date: 'yyyy-MM-dd HH:mm:ss' : 'UTC' }}</td>
              <td>{{ actionLabel(decision.action) }}</td>
              <td>{{ decision.outcome === 'SUCCEEDED' ? 'Succeeded' : 'Failed' }}</td>
              <td>{{ decision.subjectRef }}</td>
              <td>{{ decision.reason === null ? '' : rejectReasonLabel(decision.reason) }}</td>
              <td>
                @for (finding of decision.findings; track $index) {
                  <code>{{ finding }}</code>{{ $last ? '' : ', ' }}
                }
              </td>
            </tr>
          }
        </tbody>
      </table>
    }
  `,
  styles: `
    table { border-collapse: collapse; }
    th, td { text-align: left; padding: 0.25rem 0.75rem 0.25rem 0; vertical-align: top; }
  `,
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class DecisionHistory {
  readonly decisions = input.required<readonly Decision[]>();
  readonly caption = input('Decision history');
  protected readonly actionLabel = actionLabel;
  protected readonly rejectReasonLabel = rejectReasonLabel;
}
