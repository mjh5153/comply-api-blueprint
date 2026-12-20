import { safeReturnUrl } from './signed-in.guard';

describe('safeReturnUrl', () => {
  it('RGWWEB02 keeps same-app paths and sends everything else to the drafts list', () => {
    expect(safeReturnUrl('/drafts/1?state=VALIDATED')).toBe('/drafts/1?state=VALIDATED');
    for (const value of [null, '', 'drafts', '//evil.example.test', '/\\evil.example.test', 'https://evil.example.test']) {
      expect(safeReturnUrl(value)).toBe('/drafts');
    }
  });
});
