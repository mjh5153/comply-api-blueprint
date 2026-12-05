// implements: RGW-WEB-02, RGW-WEB-03
import { InjectionToken } from '@angular/core';

/** Settings comply-web serves at /config.json from its environment, so one image serves every environment. */
export interface AppConfig {
  readonly apiOrigin: string;
  readonly firebaseApiKey: string;
  readonly operatorTenantId: string;
}

export const APP_CONFIG = new InjectionToken<AppConfig>('APP_CONFIG');

/** https origins anywhere; plain http only for localhost (local runs and Playwright). No path, no trailing slash. */
export const ORIGIN_PATTERN = /^(https:\/\/[a-z0-9.-]+|http:\/\/localhost)(:[0-9]{1,5})?$/;
export const IDENTIFIER_PATTERN = /^[A-Za-z0-9_-]{1,128}$/;

export function parseAppConfig(value: unknown): AppConfig {
  if (typeof value !== 'object' || value === null || Array.isArray(value)) {
    throw new Error('config.json is not an object');
  }
  const fields = value as Record<string, unknown>;
  return {
    apiOrigin: field(fields, 'apiOrigin', ORIGIN_PATTERN),
    firebaseApiKey: field(fields, 'firebaseApiKey', IDENTIFIER_PATTERN),
    operatorTenantId: field(fields, 'operatorTenantId', IDENTIFIER_PATTERN),
  };
}

function field(fields: Record<string, unknown>, name: string, pattern: RegExp): string {
  const value = fields[name];
  if (typeof value !== 'string' || !pattern.test(value)) {
    throw new Error(`config.json ${name} is missing or malformed`);
  }
  return value;
}

export async function loadAppConfig(fetchFn: typeof fetch = fetch): Promise<AppConfig> {
  const response = await fetchFn('/config.json', { cache: 'no-store' });
  if (!response.ok) {
    throw new Error(`config.json returned ${response.status}`);
  }
  return parseAppConfig(await response.json());
}
