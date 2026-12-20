// implements: RGW-WEB-02
import { ChangeDetectionStrategy, Component, inject } from '@angular/core';
import { MatButtonModule } from '@angular/material/button';
import { RouterLink } from '@angular/router';
import { AuthService } from '../../core/auth/auth.service';

export const REPO_URL = 'https://github.com/mjh5153/comply-api-blueprint';
const OPENAPI = `${REPO_URL}/blob/platform/platform/comply-api/src/main/resources/openapi`;

/** The three API descriptions, linked on GitHub; the API itself serves no docs (spec 2026-12-20, D6). */
export const API_SPECS: readonly { readonly name: string; readonly url: string }[] = [
  { name: 'Admin catalog API', url: `${OPENAPI}/admin-catalog.yaml` },
  { name: 'Rule lifecycle API', url: `${OPENAPI}/lifecycle.yaml` },
  { name: 'Company scan API', url: `${OPENAPI}/scan.yaml` },
];

/** The public page at "/": static content only, no API or identity calls (spec 2026-12-20, D2 and D5). */
@Component({
  selector: 'app-landing-page',
  imports: [RouterLink, MatButtonModule],
  templateUrl: './landing-page.html',
  styleUrl: './landing-page.scss',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class LandingPage {
  protected readonly auth = inject(AuthService);
  protected readonly repo = `${REPO_URL}/tree/platform`;
  protected readonly apiSpecs = API_SPECS;
}
