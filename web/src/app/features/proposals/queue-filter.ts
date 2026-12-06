// implements: RGW-UX-01
import type { ProposalStatus } from '../../core/api/comply-api';
import type { ProposalCounts } from '../../core/api/generated';

/** A queue filter: one proposal status, or every status. */
export type QueueFilter = ProposalStatus | 'all';

export interface QueueFilterOption {
  readonly value: QueueFilter;
  readonly label: string;
  /** The draft's count for this filter, or null for "all", which has no single count. */
  readonly count: (counts: ProposalCounts) => number | null;
}

/** Undecided first: the queue opens on what is waiting for a reviewer (spec section 6). */
export const QUEUE_FILTERS: readonly QueueFilterOption[] = [
  { value: 'AI_PROPOSED', label: 'Awaiting review', count: (c) => c.aiProposed },
  { value: 'VERIFIER_FAILED', label: 'Verifier failed', count: (c) => c.verifierFailed },
  { value: 'ACCEPTED', label: 'Accepted', count: (c) => c.accepted },
  { value: 'REJECTED', label: 'Rejected', count: (c) => c.rejected },
  { value: 'all', label: 'All', count: () => null },
];

/** Reads the status query parameter; a missing or unknown value opens the default, undecided view. */
export function toQueueFilter(value: string | undefined): QueueFilter {
  return QUEUE_FILTERS.find((filter) => filter.value === value)?.value ?? 'AI_PROPOSED';
}

/** j moves down and k moves up; null when the key is not a queue key or another key is held with it. */
export function queueStep(event: KeyboardEvent): 1 | -1 | null {
  if (event.altKey || event.ctrlKey || event.metaKey || event.shiftKey || isTyping(event.target)) {
    return null;
  }
  return event.key === 'j' ? 1 : event.key === 'k' ? -1 : null;
}

function isTyping(target: EventTarget | null): boolean {
  if (!(target instanceof HTMLElement)) {
    return false;
  }
  return target.isContentEditable || ['INPUT', 'TEXTAREA', 'SELECT'].includes(target.tagName);
}
