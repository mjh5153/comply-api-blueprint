import { queueStep, toQueueFilter } from './queue-filter';

function key(init: KeyboardEventInit, target?: HTMLElement): KeyboardEvent {
  const event = new KeyboardEvent('keydown', init);
  if (target !== undefined) {
    Object.defineProperty(event, 'target', { value: target });
  }
  return event;
}

describe('queue filter', () => {
  it('RGWUX01 opens on undecided proposals unless a known status is asked for', () => {
    expect(toQueueFilter(undefined)).toBe('AI_PROPOSED');
    expect(toQueueFilter('confidence')).toBe('AI_PROPOSED');
    expect(toQueueFilter('VERIFIER_FAILED')).toBe('VERIFIER_FAILED');
    expect(toQueueFilter('all')).toBe('all');
  });

  it('RGWUX01 moves with j and k only, never with modifiers or while typing', () => {
    expect(queueStep(key({ key: 'j' }))).toBe(1);
    expect(queueStep(key({ key: 'k' }))).toBe(-1);
    expect(queueStep(key({ key: 'a' }))).toBeNull();
    expect(queueStep(key({ key: 'Enter' }))).toBeNull();
    for (const modifier of ['altKey', 'ctrlKey', 'metaKey', 'shiftKey']) {
      expect(queueStep(key({ key: 'j', [modifier]: true }))).toBeNull();
    }
    expect(queueStep(key({ key: 'j' }, document.createElement('input')))).toBeNull();
    expect(queueStep(key({ key: 'k' }, document.createElement('textarea')))).toBeNull();
  });
});
