// implements: RGW-UX-02
import { ChangeDetectionStrategy, Component, computed, input } from '@angular/core';
import { type PredicateLine, toPredicateLines } from './predicate-view';

/** One line and its children, as nested lists. Text reaches the page through interpolation only. */
@Component({
  selector: 'app-predicate-line',
  template: `
    <code class="op">{{ line().op }}</code>
    @for (segment of line().segments; track $index) {
      @if (segment.code) {
        <code>{{ segment.text }}</code>
      } @else {
        <span>{{ segment.text }}</span>
      }
    }
    @if (line().children.length > 0) {
      <ul>
        @for (child of line().children; track $index) {
          <li><app-predicate-line [line]="child" /></li>
        }
      </ul>
    }
  `,
  styles: `
    .op { margin-right: 0.5rem; opacity: 0.7; }
    ul { margin: 0.25rem 0; padding-left: 1.5rem; }
  `,
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class PredicateLineView {
  readonly line = input.required<PredicateLine>();
}

@Component({
  selector: 'app-predicate-tree',
  imports: [PredicateLineView],
  template: `
    <ul class="tree" aria-label="Predicate">
      <li><app-predicate-line [line]="root()" /></li>
    </ul>
  `,
  styles: `
    .tree { margin: 0; padding-left: 0; list-style: none; }
  `,
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class PredicateTree {
  readonly predicate = input.required<unknown>();
  protected readonly root = computed(() => toPredicateLines(this.predicate()));
}
