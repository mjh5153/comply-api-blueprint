import { loadAppConfig, parseAppConfig } from './app-config';

const VALID = { apiOrigin: 'https://api.example.test', firebaseApiKey: 'fake-api-key', operatorTenantId: 'operators-1a2b' };

describe('app config', () => {
  it('RGWWEB03 accepts https origins and localhost only', () => {
    expect(parseAppConfig(VALID)).toEqual(VALID);
    expect(parseAppConfig({ ...VALID, apiOrigin: 'http://localhost:8080' }).apiOrigin).toBe('http://localhost:8080');
    for (const apiOrigin of [
      'http://api.example.test',
      'https://api.example.test/',
      'https://api.example.test/v1',
      "https://a.test; script-src 'unsafe-inline'",
      'javascript:alert(1)',
    ]) {
      expect(() => parseAppConfig({ ...VALID, apiOrigin })).toThrow('apiOrigin');
    }
  });

  it('RGWWEB03 rejects malformed identifiers and non-objects', () => {
    expect(() => parseAppConfig({ ...VALID, firebaseApiKey: 'a"b' })).toThrow('firebaseApiKey');
    expect(() => parseAppConfig({ ...VALID, operatorTenantId: '' })).toThrow('operatorTenantId');
    expect(() => parseAppConfig(null)).toThrow('not an object');
    expect(() => parseAppConfig([VALID])).toThrow('not an object');
  });

  it('RGWWEB03 loads /config.json without the HTTP cache', async () => {
    const fetchFn = vi.fn().mockResolvedValue(new Response(JSON.stringify(VALID), { status: 200 }));
    await expect(loadAppConfig(fetchFn)).resolves.toEqual(VALID);
    expect(fetchFn).toHaveBeenCalledWith('/config.json', { cache: 'no-store' });
    fetchFn.mockResolvedValue(new Response('', { status: 404 }));
    await expect(loadAppConfig(fetchFn)).rejects.toThrow('404');
  });
});
