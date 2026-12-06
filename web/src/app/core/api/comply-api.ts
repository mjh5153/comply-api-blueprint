// implements: RGW-WEB-02
import { HttpClient, HttpParams } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';
import type { Observable } from 'rxjs';
import { APP_CONFIG } from '../config/app-config';
import type { ListDraftsData, ListDraftsResponse } from './generated';
import type { Me } from './me';

/**
 * Typed calls to comply-api. Paths and shapes come from the generated types (src/app/core/api/generated), so a
 * changed path or field in admin-catalog.yaml fails compilation here. Later phases add one method per operation.
 */
@Injectable({ providedIn: 'root' })
export class ComplyApi {
  private readonly http = inject(HttpClient);
  private readonly origin = inject(APP_CONFIG).apiOrigin;

  me(): Observable<Me> {
    return this.http.get<Me>(`${this.origin}/v1/me`);
  }

  listDrafts(query: NonNullable<ListDraftsData['query']> = {}): Observable<ListDraftsResponse> {
    const path: ListDraftsData['url'] = '/v1/admin/catalog-drafts';
    return this.http.get<ListDraftsResponse>(this.origin + path, { params: toParams(query) });
  }
}

function toParams(query: Record<string, string | number | undefined>): HttpParams {
  let params = new HttpParams();
  for (const [key, value] of Object.entries(query)) {
    if (value !== undefined) {
      params = params.set(key, String(value));
    }
  }
  return params;
}
