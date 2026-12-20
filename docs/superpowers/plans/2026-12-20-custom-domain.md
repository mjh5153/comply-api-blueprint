# Custom domain and landing page Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Serve the Comply platform at `comply.investcross.com` (comply-web, with a public landing page at `/`) and
`api.comply.investcross.com` (comply-api) in dev, with no change to `main` or Render.

**Architecture:** Optional Terraform inputs add Cloud Run domain mappings and a second CORS origin; a flag switches
comply-web to the custom API hostname in a separate apply. comply-web gains a public `LandingPage` at `/`, the
workbench keeps its paths behind `signedInGuard`, and sign-in lands on `/drafts` by default. DNS records live at
NameBright and are entered by hand.

**Tech Stack:** Terraform 1.9.8 with `hashicorp/google ~> 6.0`, Angular 22 with Angular Material, Vitest (via
`ng test`), Playwright 1.65, nginx, JUnit 5 with AssertJ (`InfraPolicyTest`).

**Spec:** `docs/superpowers/specs/2026-12-20-custom-domain-design.md` (approved 2026-12-20).

## Global Constraints

- Work only on branch `custom-domain` in the worktree `.claude/worktrees/custom-domain`, merged into `platform` by
  PR. Never touch `main`, `render.yaml` or Render.
- Hostnames, verbatim: `comply.investcross.com` (web) and `api.comply.investcross.com` (API).
- The new Terraform inputs default to `""` / `false`. With the defaults, every stack behaves exactly as today.
- The `run.app` web origin stays in `COMPLY_WEB_ORIGINS` beside the custom origin.
- The security headers do not change. Every landing asset comes from the site itself; SVGs use presentation
  attributes only (no `style` attribute, no `<style>` element), because the CSP has no `'unsafe-inline'`.
- Repo links point at `https://github.com/mjh5153/comply-api-blueprint`, and at its `platform` branch
  (`/tree/platform`, `/blob/platform/...`), because `main` is the Render prototype.
- Landing copy must not call the platform production-ready (platform README: "Not production-ready").
- Requirement tags reuse existing rows: `RGW-TF-01` for Terraform, `RGW-WEB-02` for routes, sign-in and the landing
  page, `RGW-WEB-03` for served HTML. No new register rows.
- Commits: plain messages, no `Co-Authored-By` or "Generated with" trailers.
- No GCP, DNS or Identity Platform change without the user's explicit approval for that step (Task 6).

## File map

| File | Change | Responsibility |
|---|---|---|
| `infra/terraform/modules/comply-stack/main.tf` | Modify | Domain variables, mappings, origins, outputs |
| `infra/terraform/env/dev/main.tf`, `infra/terraform/env/prod/main.tf` | Modify | Pass the three inputs through; expose the public URLs |
| `platform/comply-traceability-check/src/test/java/io/github/mjh5153/comply/trace/InfraPolicyTest.java` | Modify | Pin the new Terraform shape |
| `web/src/app/core/auth/signed-in.guard.ts` (+ spec) | Modify | Default destination after sign-in is `/drafts` |
| `web/src/app/features/landing/landing-page.{ts,html,scss,spec.ts}` | Create | The public landing page |
| `web/src/app/app.routes.ts`, `web/src/app/app.routes.spec.ts` | Modify / Create | Public `/`, guarded workbench |
| `web/e2e/fakes.ts`, `web/e2e/sign-in.spec.ts`, `web/e2e-journey/journey.spec.ts` | Modify | Tests that assumed `/` redirects to sign-in |
| `web/e2e/landing.spec.ts` | Create | Landing page and link-preview tags, served by the real image |
| `web/public/landing/architecture.svg`, `drafts.png`, `proposals.png`, `review.png`, `web/public/og.png` | Create | Landing assets |
| `web/src/index.html` | Modify | Open Graph and Twitter tags |
| `docs/runbooks/operations.md`, `docs/adr/ADR-016-custom-domains.md`, `platform/README.md`, `web/README.md` | Modify / Create | Operations and decision record |

---

### Task 1: Terraform domain mappings, origins and outputs

**Files:**
- Modify: `infra/terraform/modules/comply-stack/main.tf` (variables near `variable "web_image"` line 43; `locals` near
  line 256; `module "api"` env line ~298; `module "web"` env line ~353; outputs near line 640)
- Modify: `infra/terraform/env/dev/main.tf`, `infra/terraform/env/prod/main.tf`
- Test: `platform/comply-traceability-check/src/test/java/io/github/mjh5153/comply/trace/InfraPolicyTest.java`

**Interfaces:**
- Produces (stack inputs): `web_domain` (string, default `""`), `api_domain` (string, default `""`),
  `web_api_origin_use_custom` (bool, default `false`). The same three names exist in both env roots and pass straight
  through.
- Produces (outputs, stack and both env roots): `web_public_url`, `api_public_url`.
- Produces (resources): `google_cloud_run_domain_mapping.web`, `google_cloud_run_domain_mapping.api` (count 0 or 1),
  `terraform_data.web_api_origin_check`.

- [ ] **Step 1: Write the failing test**

In `RGWTF01_complyWebRunsAsItsOwnAccountWithoutSecretsScalesToZeroAndIsTheApisOnlyCorsOrigin`, replace

```java
        assertSetting(webEnv, "COMPLY_API_ORIGIN", "module.api.uri");
```

with

```java
        assertSetting(webEnv, "COMPLY_API_ORIGIN",
                "var.web_api_origin_use_custom ? local.api_public_origin : module.api.uri");
```

and replace

```java
        // The API allows exactly that origin, and Terraform derives it before comply-web exists.
        assertSetting(block(block(stack, "module \"api\""), "env = {"), "COMPLY_WEB_ORIGINS", "local.web_origin");
```

with

```java
        // The API allows that origin, plus the custom web origin when one is set, and Terraform derives both before
        // comply-web exists.
        assertSetting(block(block(stack, "module \"api\""), "env = {"), "COMPLY_WEB_ORIGINS",
                "join(\",\", compact([local.custom_web_origin, local.web_origin]))");
```

Then add this method after it:

```java
    @Test
    @Tag("RGW-TF-01")
    void RGWTF01_customDomainsAreOptionalAndMapEachHostnameToItsOwnService() throws IOException {
        String stack = module("comply-stack");

        // Both hostnames default to empty, which means no mapping, the run.app origin only, and today's API URL.
        for (String name : List.of("web_domain", "api_domain")) {
            String variable = block(stack, "variable \"" + name + "\"");
            assertSetting(variable, "default", "\"\"");
            assertThat(variable).contains("var." + name + " == \"\" || can(regex(");
        }
        assertSetting(block(stack, "variable \"web_api_origin_use_custom\""), "default", "false");

        Map<String, String> routes = Map.of("web", "module.web.name", "api", "module.api.name");
        for (Map.Entry<String, String> route : routes.entrySet()) {
            String mapping = block(stack, "resource \"google_cloud_run_domain_mapping\" \"" + route.getKey() + "\"");
            assertSetting(mapping, "count", "var." + route.getKey() + "_domain == \"\" ? 0 : 1");
            assertSetting(mapping, "name", "var." + route.getKey() + "_domain");
            assertSetting(mapping, "location", "var.region");
            assertSetting(block(mapping, "metadata {"), "namespace", "var.project_id");
            assertSetting(block(mapping, "spec {"), "route_name", route.getValue());
        }

        String locals = block(stack, "locals {");
        assertSetting(locals, "custom_web_origin", "var.web_domain == \"\" ? \"\" : \"https://${var.web_domain}\"");
        assertSetting(locals, "api_public_origin", "var.api_domain == \"\" ? module.api.uri : \"https://${var.api_domain}\"");

        // Switching comply-web to the custom API hostname is refused while that hostname is not set.
        assertSetting(block(block(block(stack, "resource \"terraform_data\" \"web_api_origin_check\""), "lifecycle {"),
                "precondition {"), "condition", "!var.web_api_origin_use_custom || var.api_domain != \"\"");

        assertSetting(block(stack, "output \"web_public_url\""), "value",
                "var.web_domain == \"\" ? module.web.uri : local.custom_web_origin");
        assertSetting(block(stack, "output \"api_public_url\""), "value", "local.api_public_origin");

        for (String name : List.of("dev", "prod")) {
            String env = env(name);
            String stackBlock = block(env, "module \"stack\"");
            for (String input : List.of("web_domain", "api_domain", "web_api_origin_use_custom")) {
                assertSetting(stackBlock, input, "var." + input);
            }
            assertSetting(block(env, "variable \"web_domain\""), "default", "\"\"");
            assertSetting(block(env, "variable \"api_domain\""), "default", "\"\"");
            assertSetting(block(env, "variable \"web_api_origin_use_custom\""), "default", "false");
            assertSetting(block(env, "output \"web_public_url\""), "value", "module.stack.web_public_url");
            assertSetting(block(env, "output \"api_public_url\""), "value", "module.stack.api_public_url");
        }
    }
```

Add `import java.util.Map;` with the other `java.util` imports if it is not there.

- [ ] **Step 2: Run the test to verify it fails**

Run: `./platform/mvnw -B -q -f platform/pom.xml -pl comply-traceability-check -am -Dtest=InfraPolicyTest -Dsurefire.failIfNoSpecifiedTests=false test`
Expected: FAIL. `RGWTF01_complyWeb…` fails on `COMPLY_API_ORIGIN`, and `RGWTF01_customDomains…` fails on
`block variable "web_domain"`.

- [ ] **Step 3: Add the variables to the stack**

In `infra/terraform/modules/comply-stack/main.tf`, directly after the `variable "operator_idp_tenant_id"` block:

```hcl
variable "web_domain" {
  type        = string
  default     = ""
  description = "comply-web's public hostname (Cloud Run domain mapping); empty means no mapping"
  validation {
    condition     = var.web_domain == "" || can(regex("^[a-z0-9]([a-z0-9-]*[a-z0-9])?(\\.[a-z0-9]([a-z0-9-]*[a-z0-9])?)+$", var.web_domain))
    error_message = "web_domain must be empty or a lower-case hostname, without a scheme, path or trailing dot."
  }
}

variable "api_domain" {
  type        = string
  default     = ""
  description = "comply-api's public hostname (Cloud Run domain mapping); empty means no mapping"
  validation {
    condition     = var.api_domain == "" || can(regex("^[a-z0-9]([a-z0-9-]*[a-z0-9])?(\\.[a-z0-9]([a-z0-9-]*[a-z0-9])?)+$", var.api_domain))
    error_message = "api_domain must be empty or a lower-case hostname, without a scheme, path or trailing dot."
  }
}

variable "web_api_origin_use_custom" {
  type        = bool
  default     = false
  description = "Points comply-web at https://<api_domain>; turn on in its own apply, once that certificate is active"
}
```

- [ ] **Step 4: Add the locals, origins, mappings, check and outputs**

In the existing `locals` block, after `web_origin = …`, add:

```hcl
  # The custom hostnames (spec 2026-12-20 custom domain): empty unless set, so the run.app URLs keep working.
  custom_web_origin = var.web_domain == "" ? "" : "https://${var.web_domain}"
  api_public_origin = var.api_domain == "" ? module.api.uri : "https://${var.api_domain}"
```

In `module "api"`'s `env`, replace the `COMPLY_WEB_ORIGINS` line and its comment with:

```hcl
    # The workbench's origins (RGW spec section 1 decision 2): the custom one when set, and always the run.app one.
    COMPLY_WEB_ORIGINS = join(",", compact([local.custom_web_origin, local.web_origin]))
```

In `module "web"`'s `env`, replace `COMPLY_API_ORIGIN = module.api.uri` with:

```hcl
    COMPLY_API_ORIGIN         = var.web_api_origin_use_custom ? local.api_public_origin : module.api.uri
```

After the `module "web"` block, add:

```hcl
# Custom hostnames (spec 2026-12-20 custom domain). Google issues each certificate once the hostname's CNAME points at
# ghs.googlehosted.com and the domain is verified for the account that applies (runbook, "Custom domains").
resource "google_cloud_run_domain_mapping" "web" {
  count    = var.web_domain == "" ? 0 : 1
  project  = var.project_id
  location = var.region
  name     = var.web_domain
  metadata {
    namespace = var.project_id
  }
  spec {
    route_name = module.web.name
  }
}

resource "google_cloud_run_domain_mapping" "api" {
  count    = var.api_domain == "" ? 0 : 1
  project  = var.project_id
  location = var.region
  name     = var.api_domain
  metadata {
    namespace = var.project_id
  }
  spec {
    route_name = module.api.name
  }
}

resource "terraform_data" "web_api_origin_check" {
  lifecycle {
    precondition {
      condition     = !var.web_api_origin_use_custom || var.api_domain != ""
      error_message = "web_api_origin_use_custom needs api_domain."
    }
  }
}
```

After `output "web_uri"`, add:

```hcl
output "web_public_url" {
  value = var.web_domain == "" ? module.web.uri : local.custom_web_origin
}

output "api_public_url" {
  value = local.api_public_origin
}
```

- [ ] **Step 5: Wire both env roots**

In each of `infra/terraform/env/dev/main.tf` and `infra/terraform/env/prod/main.tf`, after `variable
"operator_idp_tenant_id"`:

```hcl
variable "web_domain" {
  type        = string
  description = "comply-web's public hostname; empty means no custom domain"
  default     = ""
}

variable "api_domain" {
  type        = string
  description = "comply-api's public hostname; empty means no custom domain"
  default     = ""
}

variable "web_api_origin_use_custom" {
  type        = bool
  description = "Points comply-web at https://<api_domain>; its own approved apply, after the certificate is active"
  default     = false
}
```

In `module "stack"`, after `operator_idp_tenant_id = var.operator_idp_tenant_id`:

```hcl

  # Custom domains (spec 2026-12-20); each change is its own approved apply.
  web_domain                = var.web_domain
  api_domain                = var.api_domain
  web_api_origin_use_custom = var.web_api_origin_use_custom
```

After `output "web_uri"`:

```hcl
output "web_public_url" {
  value = module.stack.web_public_url
}

output "api_public_url" {
  value = module.stack.api_public_url
}
```

If prod's `module "stack"` has no `operator_idp_tenant_id` line, add the three inputs after `web_image`.

- [ ] **Step 6: Run the test to verify it passes**

Run: `./platform/mvnw -B -q -f platform/pom.xml -pl comply-traceability-check -am -Dtest=InfraPolicyTest -Dsurefire.failIfNoSpecifiedTests=false test`
Expected: PASS, every `InfraPolicyTest` method.

- [ ] **Step 7: Format and validate offline**

Run:

```bash
terraform -chdir=infra/terraform fmt -recursive
terraform -chdir=infra/terraform fmt -check -recursive
for env in dev prod; do
  terraform -chdir=infra/terraform/env/$env init -backend=false -input=false >/dev/null
  terraform -chdir=infra/terraform/env/$env validate
done
```

Expected: `fmt -check` prints nothing; `Success! The configuration is valid.` twice. If `fmt` realigned anything, rerun
Step 6. `validate` does not evaluate variable values: the real plan in Task 6 is what shows the mappings.

- [ ] **Step 8: Commit**

```bash
git add infra/terraform platform/comply-traceability-check
git commit -m "Add optional Cloud Run domain mappings and a second CORS origin for comply-web"
```

---

### Task 2: Sign-in lands on `/drafts` by default

**Files:**
- Modify: `web/src/app/core/auth/signed-in.guard.ts`
- Test: `web/src/app/core/auth/signed-in.guard.spec.ts`

**Interfaces:**
- Produces: `safeReturnUrl(value: string | null): string`, which now returns `'/drafts'` for a missing or unsafe value
  (it was `'/'`). `SignInPage.submit` already calls it, so no other change is needed.

- [ ] **Step 1: Write the failing test**

Replace the body of `web/src/app/core/auth/signed-in.guard.spec.ts` with:

```ts
import { safeReturnUrl } from './signed-in.guard';

describe('safeReturnUrl', () => {
  it('RGWWEB02 keeps same-app paths and sends everything else to the drafts list', () => {
    expect(safeReturnUrl('/drafts/1?state=VALIDATED')).toBe('/drafts/1?state=VALIDATED');
    for (const value of [null, '', 'drafts', '//evil.example.test', '/\\evil.example.test', 'https://evil.example.test']) {
      expect(safeReturnUrl(value)).toBe('/drafts');
    }
  });
});
```

- [ ] **Step 2: Run it to verify it fails**

Run: `cd web && npm test -- --include src/app/core/auth/signed-in.guard.spec.ts`
Expected: FAIL, `expected '/' to be '/drafts'`.

- [ ] **Step 3: Implement**

In `web/src/app/core/auth/signed-in.guard.ts`, replace `safeReturnUrl`:

```ts
/**
 * Only same-app paths: "/x" but never "//host" or "/\host", so sign-in cannot redirect off the app. Anything else
 * goes to the drafts list, because "/" is the public landing page.
 */
export function safeReturnUrl(value: string | null): string {
  return value !== null && /^\/(?![/\\])/.test(value) ? value : '/drafts';
}
```

- [ ] **Step 4: Run it to verify it passes**

Run: `cd web && npm test -- --include src/app/core/auth/signed-in.guard.spec.ts`
Expected: PASS.

- [ ] **Step 5: Commit**

```bash
git add web/src/app/core/auth/signed-in.guard.ts web/src/app/core/auth/signed-in.guard.spec.ts
git commit -m "Send operators to the drafts list after sign-in when no page is given"
```

---

### Task 3: Public landing page at `/`

**Files:**
- Create: `web/src/app/features/landing/landing-page.ts`, `landing-page.html`, `landing-page.scss`,
  `landing-page.spec.ts`
- Create: `web/public/landing/architecture.svg`
- Modify: `web/src/app/app.routes.ts`
- Create: `web/src/app/app.routes.spec.ts`
- Modify: `web/e2e/fakes.ts`, `web/e2e/sign-in.spec.ts`, `web/e2e-journey/journey.spec.ts`
- Create: `web/e2e/landing.spec.ts`

**Interfaces:**
- Consumes: `AuthService.signedIn: Signal<boolean>`; `safeReturnUrl` from Task 2.
- Produces: `LandingPage` (selector `app-landing-page`); `REPO_URL`, `API_SPECS: readonly { name: string; url:
  string }[]` exported from `landing-page.ts`; e2e `signIn(page, path = '/drafts')`.
- Images referenced but added in Task 4: `landing/drafts.png`, `landing/proposals.png`, `landing/review.png`. Until
  Task 4 they 404, and no test in this task asserts that they load.

- [ ] **Step 1: Write the failing unit tests**

`web/src/app/features/landing/landing-page.spec.ts`:

```ts
import { signal } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { AuthService } from '../../core/auth/auth.service';
import { API_SPECS, LandingPage, REPO_URL } from './landing-page';

function render(signedIn: boolean): HTMLElement {
  TestBed.configureTestingModule({
    providers: [provideRouter([]), { provide: AuthService, useValue: { signedIn: signal(signedIn) } }],
  });
  const fixture = TestBed.createComponent(LandingPage);
  fixture.detectChanges();
  return fixture.nativeElement as HTMLElement;
}

describe('LandingPage', () => {
  it('RGWWEB02 offers sign-in to a visitor', () => {
    const button = render(false).querySelector<HTMLAnchorElement>('a.primary');
    expect(button?.textContent?.trim()).toBe('Sign in to the workbench');
    expect(button?.getAttribute('href')).toBe('/sign-in');
  });

  it('RGWWEB02 opens the workbench for an operator who is already signed in', () => {
    const button = render(true).querySelector<HTMLAnchorElement>('a.primary');
    expect(button?.textContent?.trim()).toBe('Open workbench');
    expect(button?.getAttribute('href')).toBe('/drafts');
  });

  it('RGWWEB02 links only to the platform branch of the public repository', () => {
    const page = render(false);
    const external = [...page.querySelectorAll<HTMLAnchorElement>('a[href^="http"]')].map((a) => a.href);
    expect(external).toEqual([`${REPO_URL}/tree/platform`, ...API_SPECS.map((spec) => spec.url)]);
    for (const url of external) {
      expect(url.startsWith(`${REPO_URL}/`)).toBe(true);
    }
    expect(API_SPECS.map((spec) => spec.url.split('/').at(-1))).toEqual([
      'admin-catalog.yaml',
      'lifecycle.yaml',
      'scan.yaml',
    ]);
  });

  it('RGWWEB02 shows the architecture and three workbench screens with text alternatives', () => {
    const images = [...render(false).querySelectorAll('img')];
    expect(images.map((image) => image.getAttribute('src'))).toEqual([
      'landing/architecture.svg',
      'landing/drafts.png',
      'landing/proposals.png',
      'landing/review.png',
    ]);
    for (const image of images) {
      expect(image.getAttribute('alt')?.length ?? 0).toBeGreaterThan(20);
    }
  });
});
```

`web/src/app/app.routes.spec.ts`:

```ts
import { signal } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { Router } from '@angular/router';
import { provideRouter } from '@angular/router';
import { RouterTestingHarness } from '@angular/router/testing';
import { routes } from './app.routes';
import { AuthService } from './core/auth/auth.service';
import { signedInGuard } from './core/auth/signed-in.guard';
import { LandingPage } from './features/landing/landing-page';

describe('routes', () => {
  it('RGWWEB02 the landing page at / is public and every workbench page keeps the guard', () => {
    const landing = routes.find((route) => route.path === '' && route.pathMatch === 'full');
    expect(landing?.component).toBe(LandingPage);
    expect(landing?.canActivate).toBeUndefined();
    const guarded = routes.filter((route) => route.canActivate?.includes(signedInGuard));
    expect(guarded).toHaveLength(1);
    expect(guarded[0].children?.map((child) => child.path)).toEqual([
      'drafts',
      'drafts/:draftId',
      'drafts/:draftId/proposals',
      'drafts/:draftId/proposals/:proposalId',
    ]);
    expect(routes.at(-1)).toEqual({ path: '**', redirectTo: '' });
  });

  it('RGWWEB02 a visitor who is not signed in stays on / and unknown paths come back to it', async () => {
    TestBed.configureTestingModule({
      providers: [provideRouter(routes), { provide: AuthService, useValue: { signedIn: signal(false) } }],
    });
    const harness = await RouterTestingHarness.create();
    await harness.navigateByUrl('/', LandingPage);
    expect(TestBed.inject(Router).url).toBe('/');
    await harness.navigateByUrl('/nowhere', LandingPage);
    expect(TestBed.inject(Router).url).toBe('/');
  });
});
```

- [ ] **Step 2: Run them to verify they fail**

Run: `cd web && npm test -- --include src/app/features/landing/landing-page.spec.ts --include src/app/app.routes.spec.ts`
Expected: FAIL to compile, `Cannot find module './landing-page'`.

- [ ] **Step 3: Write the component**

`web/src/app/features/landing/landing-page.ts`:

```ts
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
```

`web/src/app/features/landing/landing-page.html`:

```html
<article class="landing">
  <header class="hero">
    <h1>Comply</h1>
    <p class="lede">Rule governance for compliance teams: regulatory sources in, reviewed and published rulesets out.</p>
    @if (auth.signedIn()) {
      <a mat-flat-button class="primary" routerLink="/drafts">Open workbench</a>
    } @else {
      <a mat-flat-button class="primary" routerLink="/sign-in">Sign in to the workbench</a>
    }
    <p class="note">The workbench is for invited operators. This is a development environment, not a production service.</p>
  </header>

  <section aria-labelledby="landing-what">
    <h2 id="landing-what">What it does</h2>
    <p>
      Comply crawls allow-listed regulatory sources such as NIST SP 800-53 and the HIPAA Security Rule, and normalizes
      them into draft rule catalogs. Every change goes through human review, with separation of duties, before it is
      published. AI can propose rule changes, but a proposal never publishes itself: an operator accepts or rejects it
      in the workbench. Companies are then scanned against the published ruleset.
    </p>
  </section>

  <section aria-labelledby="landing-architecture">
    <h2 id="landing-architecture">Architecture</h2>
    <img
      src="landing/architecture.svg"
      width="960"
      height="540"
      alt="Architecture: the browser loads comply-web and calls comply-api with an Identity Platform token. comply-api, comply-scan-worker and comply-ingestion run on Cloud Run in us-central1, share a private Cloud SQL PostgreSQL database, and exchange work through Pub/Sub; comply-api can ask Vertex AI for rule proposals."
    />
  </section>

  <section aria-labelledby="landing-screens">
    <h2 id="landing-screens">The workbench</h2>
    <div class="screens">
      <figure>
        <img src="landing/drafts.png" width="1280" height="800" alt="The drafts list, showing draft rule catalogs for NIST SP 800-53 and HIPAA awaiting review." />
        <figcaption>Draft rule catalogs awaiting review.</figcaption>
      </figure>
      <figure>
        <img src="landing/proposals.png" width="1280" height="800" alt="The proposal queue for the HIPAA draft, listing AI-proposed rule changes by section." />
        <figcaption>The proposal queue for one draft.</figcaption>
      </figure>
      <figure>
        <img src="landing/review.png" width="1280" height="800" alt="Reviewing one AI proposal next to the regulation's source text, with accept and reject actions." />
        <figcaption>Reviewing an AI proposal against the source text.</figcaption>
      </figure>
    </div>
  </section>

  <section aria-labelledby="landing-code">
    <h2 id="landing-code">Code and API</h2>
    <ul>
      <li><a [href]="repo">Source on GitHub</a>: Spring Boot, Angular and Terraform on Google Cloud.</li>
      @for (spec of apiSpecs; track spec.url) {
        <li><a [href]="spec.url">{{ spec.name }}</a> (OpenAPI)</li>
      }
    </ul>
  </section>
</article>
```

`web/src/app/features/landing/landing-page.scss`:

```scss
.landing {
  max-width: 64rem;
  margin: 0 auto;
  padding: 2rem 1.5rem 4rem;
}

.hero {
  padding: 2rem 0 1rem;

  h1 {
    margin: 0 0 0.5rem;
    font-size: 2.5rem;
  }
}

.lede {
  font-size: 1.25rem;
  max-width: 40rem;
}

.note {
  margin-top: 1rem;
  font-size: 0.875rem;
  opacity: 0.8;
}

section {
  margin-top: 2.5rem;
}

img {
  display: block;
  max-width: 100%;
  height: auto;
  border: 1px solid rgb(0 0 0 / 12%);
  border-radius: 8px;
}

.screens {
  display: grid;
  gap: 1.5rem;
  grid-template-columns: repeat(auto-fit, minmax(18rem, 1fr));
}

figure {
  margin: 0;
}

figcaption {
  margin-top: 0.5rem;
  font-size: 0.875rem;
}
```

- [ ] **Step 4: Add the architecture diagram**

`web/public/landing/architecture.svg` (presentation attributes only; see Global Constraints):

```svg
<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 960 540" width="960" height="540" role="img" aria-labelledby="t">
  <title id="t">Comply architecture</title>
  <defs>
    <marker id="a" viewBox="0 0 10 10" refX="9" refY="5" markerWidth="7" markerHeight="7" orient="auto-start-reverse">
      <path d="M0 0L10 5L0 10z" fill="#3949ab"/>
    </marker>
  </defs>
  <rect width="960" height="540" fill="#ffffff"/>
  <rect x="230" y="50" width="710" height="470" rx="12" fill="#f5f7ff" stroke="#9fa8da" stroke-dasharray="6 4"/>
  <text x="250" y="78" font-family="system-ui, sans-serif" font-size="14" fill="#3949ab">Google Cloud · us-central1</text>
  <g font-family="system-ui, sans-serif" text-anchor="middle" fill="#1a237e">
    <rect x="30" y="230" width="160" height="70" rx="8" fill="#ffffff" stroke="#3949ab"/>
    <text x="110" y="260" font-size="16" font-weight="600">Browser</text>
    <text x="110" y="282" font-size="13">operator</text>
    <rect x="30" y="410" width="160" height="70" rx="8" fill="#ffffff" stroke="#3949ab"/>
    <text x="110" y="440" font-size="16" font-weight="600">Identity Platform</text>
    <text x="110" y="462" font-size="13">sign-in, ID tokens</text>
    <rect x="260" y="100" width="190" height="70" rx="8" fill="#ffffff" stroke="#3949ab"/>
    <text x="355" y="130" font-size="16" font-weight="600">comply-web</text>
    <text x="355" y="152" font-size="13">Angular on nginx</text>
    <rect x="260" y="300" width="190" height="70" rx="8" fill="#ffffff" stroke="#3949ab"/>
    <text x="355" y="330" font-size="16" font-weight="600">comply-api</text>
    <text x="355" y="352" font-size="13">Spring Boot</text>
    <rect x="530" y="170" width="180" height="70" rx="8" fill="#ffffff" stroke="#3949ab"/>
    <text x="620" y="200" font-size="16" font-weight="600">Pub/Sub</text>
    <text x="620" y="222" font-size="13">scan requests</text>
    <rect x="530" y="300" width="180" height="70" rx="8" fill="#ffffff" stroke="#3949ab"/>
    <text x="620" y="330" font-size="16" font-weight="600">Cloud SQL</text>
    <text x="620" y="352" font-size="13">PostgreSQL, private IP</text>
    <rect x="530" y="430" width="180" height="70" rx="8" fill="#ffffff" stroke="#3949ab"/>
    <text x="620" y="460" font-size="16" font-weight="600">Vertex AI</text>
    <text x="620" y="482" font-size="13">rule proposals, opt-in</text>
    <rect x="760" y="170" width="160" height="70" rx="8" fill="#ffffff" stroke="#3949ab"/>
    <text x="840" y="200" font-size="16" font-weight="600">comply-scan-worker</text>
    <text x="840" y="222" font-size="13">company scans</text>
    <rect x="760" y="300" width="160" height="70" rx="8" fill="#ffffff" stroke="#3949ab"/>
    <text x="840" y="330" font-size="16" font-weight="600">comply-ingestion</text>
    <text x="840" y="352" font-size="13">crawls sources</text>
  </g>
  <g stroke="#3949ab" stroke-width="2" fill="none" marker-end="url(#a)">
    <path d="M190 250L260 140"/>
    <path d="M190 280L260 330"/>
    <path d="M110 300L110 410"/>
    <path d="M450 335L530 335"/>
    <path d="M450 315L530 215"/>
    <path d="M710 205L760 205"/>
    <path d="M800 240L690 300"/>
    <path d="M760 335L710 335"/>
    <path d="M430 370L530 460"/>
  </g>
  <g font-family="system-ui, sans-serif" font-size="12" fill="#3949ab">
    <text x="200" y="320">HTTPS + ID token</text>
    <text x="118" y="360">sign-in</text>
  </g>
</svg>
```

- [ ] **Step 5: Change the routes**

Replace `web/src/app/app.routes.ts` with:

```ts
// implements: RGW-WEB-02, RGW-UX-01
import type { Routes } from '@angular/router';
import { SignInPage } from './core/auth/sign-in-page';
import { signedInGuard } from './core/auth/signed-in.guard';
import { LandingPage } from './features/landing/landing-page';

/** "/" is the public landing page; every workbench page needs a session, and feature pages load on first visit. */
export const routes: Routes = [
  { path: '', pathMatch: 'full', component: LandingPage, title: 'Comply · Rule governance for compliance teams' },
  { path: 'sign-in', component: SignInPage, title: 'Sign in · Comply' },
  {
    path: '',
    canActivate: [signedInGuard],
    children: [
      {
        path: 'drafts',
        title: 'Drafts · Comply',
        loadComponent: () => import('./features/drafts/drafts-page').then((m) => m.DraftsPage),
      },
      {
        path: 'drafts/:draftId',
        title: 'Draft · Comply',
        loadComponent: () => import('./features/drafts/draft-page').then((m) => m.DraftPage),
      },
      {
        path: 'drafts/:draftId/proposals',
        title: 'Proposals · Comply',
        loadComponent: () => import('./features/proposals/queue-page').then((m) => m.QueuePage),
      },
      {
        path: 'drafts/:draftId/proposals/:proposalId',
        title: 'Review proposal · Comply',
        loadComponent: () => import('./features/proposals/workbench-page').then((m) => m.WorkbenchPage),
      },
    ],
  },
  { path: '**', redirectTo: '' },
];
```

- [ ] **Step 6: Run the unit tests to verify they pass**

Run: `cd web && npm test`
Expected: PASS, the whole unit suite. `app.spec.ts` uses its own routes and is unaffected.

- [ ] **Step 7: Update the e2e tests that assumed `/` opens sign-in**

In `web/e2e/fakes.ts`, change the helper's default path:

```ts
export async function signIn(page: Page, path = '/drafts'): Promise<void> {
```

In `web/e2e/sign-in.spec.ts`, in `RGWWEB02 the skip link moves focus to main without leaving the page`, replace

```ts
  await page.goto('/');
  await expect(page).toHaveURL(/\/sign-in/);
```

with

```ts
  await page.goto('/drafts');
  await expect(page).toHaveURL(/\/sign-in/);
```

In `web/e2e-journey/journey.spec.ts`, in `RGWUX05 the sign-in page and the drafts list have no axe violations`,
replace `await page.goto('/');` with `await page.goto('/sign-in');`.

Create `web/e2e/landing.spec.ts`:

```ts
import { expect, test } from '@playwright/test';
import { installFakes, watchCspViolations } from './fakes';

const REPO = 'https://github.com/mjh5153/comply-api-blueprint/';

test('RGWWEB02 a visitor sees the landing page at / without signing in, with no CSP violations', async ({ page }) => {
  const violations = await watchCspViolations(page);
  await installFakes(page);
  await page.goto('/');

  await expect(page).toHaveURL(/\/$/);
  await expect(page).toHaveTitle('Comply · Rule governance for compliance teams');
  await expect(page.getByRole('heading', { level: 1, name: 'Comply' })).toBeVisible();
  await expect(page.getByRole('img', { name: /^Architecture:/ })).toBeVisible();
  const outbound = await page.locator('a[href^="http"]').evaluateAll((links) =>
    links.map((link) => (link as HTMLAnchorElement).href),
  );
  expect(outbound).toHaveLength(4);
  for (const href of outbound) {
    expect(href.startsWith(REPO), href).toBe(true);
  }

  await page.getByRole('link', { name: 'Sign in to the workbench' }).click();
  await expect(page).toHaveURL(/\/sign-in$/);
  expect(violations).toEqual([]);
});

test('RGWWEB02 signing in from the landing page opens the drafts list', async ({ page }) => {
  await installFakes(page);
  await page.goto('/');
  await page.getByRole('link', { name: 'Sign in to the workbench' }).click();
  await page.getByLabel('Email').fill('operator@example.test');
  await page.getByLabel('Password').fill('not-a-real-password');
  await page.getByRole('button', { name: 'Sign in' }).click();

  await expect(page).toHaveURL(/\/drafts$/);
  await expect(page.getByRole('heading', { name: 'Drafts' })).toBeVisible();
});

test('RGWWEB03 the architecture diagram is served from the site itself with the security headers', async ({
  request,
}) => {
  const response = await request.get('/landing/architecture.svg');
  expect(response.status()).toBe(200);
  expect(response.headers()['content-type']).toContain('image/svg+xml');
  expect(response.headers()['content-security-policy']).toContain("default-src 'self'");
  const svg = await response.text();
  expect(svg).not.toMatch(/\sstyle=|<style/);
});
```

- [ ] **Step 8: Run lint and the e2e suite against a fresh image**

Run: `cd web && npm run lint && npm run build && npm run e2e:image && npm run e2e`
Expected: lint clean; every Playwright test passes, including the three new ones. If `docker` is not running, start
it first; the suite needs the image.

- [ ] **Step 9: Commit**

```bash
git add web/src web/public/landing/architecture.svg web/e2e web/e2e-journey
git commit -m "Add a public landing page at / and keep the workbench behind sign-in"
```

---

### Task 4: Screenshots and link previews

**Files:**
- Create: `web/public/landing/drafts.png`, `web/public/landing/proposals.png`, `web/public/landing/review.png`,
  `web/public/og.png`
- Modify: `web/src/index.html`
- Modify: `web/e2e/landing.spec.ts`

**Interfaces:**
- Consumes: e2e `installFakes(page, [200], { catalog: true })` and `signIn(page, path)` from `web/e2e/fakes.ts`; the
  image `comply-web:e2e` from Task 3.
- Produces: four PNGs served at `/landing/*.png` and `/og.png`.

The screenshots use the e2e fixture catalog (`web/e2e/fixtures/review-catalog.json`), which is fake data, never dev
data. The capture scripts live in the scratchpad and are not committed.

- [ ] **Step 1: Write the failing e2e test**

Append to `web/e2e/landing.spec.ts`:

```ts
test('RGWWEB03 the page carries link-preview tags and every landing image is served', async ({ request }) => {
  const html = await (await request.get('/')).text();
  const tags: Record<string, string> = {
    'og:type': 'website',
    'og:title': 'Comply · Rule governance for compliance teams',
    'og:url': 'https://comply.investcross.com/',
    'og:image': 'https://comply.investcross.com/og.png',
    'twitter:card': 'summary_large_image',
  };
  for (const [name, content] of Object.entries(tags)) {
    const attribute = name.startsWith('og:') ? 'property' : 'name';
    expect(html, name).toContain(`<meta ${attribute}="${name}" content="${content}">`);
  }
  expect(html).toMatch(/<meta property="og:description" content="[^"]{40,}">/);
  for (const path of ['/og.png', '/landing/drafts.png', '/landing/proposals.png', '/landing/review.png']) {
    const response = await request.get(path);
    expect(response.status(), path).toBe(200);
    expect(response.headers()['content-type'], path).toBe('image/png');
  }
});
```

- [ ] **Step 2: Run it to verify it fails**

Run: `cd web && npx playwright test e2e/landing.spec.ts -g "link-preview"` (the image from Task 3 is current)
Expected: FAIL on `og:type`.

- [ ] **Step 3: Add the meta tags**

In `web/src/index.html`, after the viewport `<meta>`:

```html
  <meta name="description" content="Comply crawls regulatory sources, puts every rule change through human review, and scans companies against the published ruleset.">
  <meta property="og:type" content="website">
  <meta property="og:title" content="Comply · Rule governance for compliance teams">
  <meta property="og:description" content="Comply crawls regulatory sources, puts every rule change through human review, and scans companies against the published ruleset.">
  <meta property="og:url" content="https://comply.investcross.com/">
  <meta property="og:image" content="https://comply.investcross.com/og.png">
  <meta name="twitter:card" content="summary_large_image">
```

- [ ] **Step 4: Capture the three screenshots**

Set `SCRATCH` to this session's scratchpad directory, then create `$SCRATCH/shots/playwright.config.ts`:

```ts
import { defineConfig, devices } from '@playwright/test';

export default defineConfig({
  testDir: '.',
  workers: 1,
  use: { baseURL: 'http://localhost:8081', viewport: { width: 1280, height: 800 } },
  projects: [{ name: 'chromium', use: { ...devices['Desktop Chrome'], viewport: { width: 1280, height: 800 } } }],
  webServer: {
    command:
      'docker run --rm --name comply-web-shots -p 8081:8080 -e COMPLY_API_ORIGIN=http://localhost:9' +
      ' -e COMPLY_FIREBASE_API_KEY=fake-api-key -e COMPLY_OPERATOR_TENANT_ID=operators-e2e comply-web:e2e',
    url: 'http://localhost:8081/config.json',
    reuseExistingServer: false,
    timeout: 60_000,
  },
});
```

and `$SCRATCH/shots/capture.spec.ts`. Replace `<WEB>` with the absolute path of the worktree's `web` directory:

```ts
import { expect, test } from '@playwright/test';
import { installFakes, signIn } from '<WEB>/e2e/fakes';

const OUT = '<WEB>/public/landing';
const HIPAA = '/drafts/d-hipaa-0001';

test('capture', async ({ page }) => {
  await installFakes(page, [200], { catalog: true });
  await signIn(page, '/drafts');
  await expect(page.getByRole('link', { name: 'nist-sp-800-53-r5-oscal' })).toBeVisible();
  await page.screenshot({ path: `${OUT}/drafts.png` });

  // Clicks, not page.goto: a reload ends the in-memory session (RGWWEB02 a reload ends the session).
  await page.getByRole('link', { name: 'ecfr-title45-hipaa' }).click();
  await page.getByRole('link', { name: 'Awaiting review: 2' }).click();
  await expect(page).toHaveURL(`${HIPAA}/proposals?status=AI_PROPOSED`);
  await expect(page.getByRole('table', { name: 'Proposals' })).toBeVisible();
  await page.screenshot({ path: `${OUT}/proposals.png` });

  await page.getByRole('table', { name: 'Proposals' }).getByRole('link').first().click();
  await expect(page.getByRole('heading', { name: 'Proposed rule' })).toBeVisible();
  await page.getByRole('button', { name: 'Show source text' }).click();
  await page.screenshot({ path: `${OUT}/review.png` });
});
```

Run: `cd web && npx playwright test -c "$SCRATCH/shots/playwright.config.ts" capture.spec.ts`
Expected: 1 passed; three 1280×800 PNGs in `web/public/landing/`.

- [ ] **Step 5: Render the link-preview card**

Create `$SCRATCH/shots/og.spec.ts`. Its inline styles are fine, because the card is only rendered to a PNG and is
never served:

```ts
import { test } from '@playwright/test';

const CARD = `<!doctype html><html><body style="margin:0">
<div style="width:1200px;height:630px;box-sizing:border-box;padding:80px;background:#1a237e;color:#fff;font-family:system-ui,sans-serif;display:flex;flex-direction:column;justify-content:center">
  <div style="font-size:96px;font-weight:700">Comply</div>
  <div style="font-size:40px;margin-top:24px;max-width:960px">Rule governance for compliance teams</div>
  <div style="font-size:28px;margin-top:48px;opacity:.8">comply.investcross.com</div>
</div></body></html>`;

test('og', async ({ page }) => {
  await page.setViewportSize({ width: 1200, height: 630 });
  await page.setContent(CARD);
  await page.screenshot({ path: '<WEB>/public/og.png' });
});
```

Run: `cd web && npx playwright test -c "$SCRATCH/shots/playwright.config.ts" og.spec.ts`
Expected: 1 passed; `web/public/og.png` is 1200×630.

- [ ] **Step 6: Human checkpoint: the user reviews the images and the copy**

Show the user the four PNGs, `architecture.svg` and the landing copy (Task 3's `landing-page.html`). Do not commit
until the user approves. Make any changes they ask for, then repeat the capture.

- [ ] **Step 7: Rebuild and run the e2e suite**

Run: `cd web && npm run build && npm run e2e:image && npm run e2e`
Expected: every Playwright test passes, including the link-preview test.

- [ ] **Step 8: Commit**

```bash
git add web/public/landing web/public/og.png web/src/index.html web/e2e/landing.spec.ts
git commit -m "Add workbench screenshots and link-preview tags to the landing page"
```

---

### Task 5: Runbook, ADR and READMEs

**Files:**
- Modify: `docs/runbooks/operations.md` (new section before `## What P5b still owes`; one sentence in "RGW-5:
  comply-web and the dev AI run")
- Create: `docs/adr/ADR-016-custom-domains.md`
- Modify: `platform/README.md` (one paragraph after the "Not production-ready" paragraph; do not touch the capability
  table, which `ReadmeTruthLabelsTest` checks)
- Modify: `web/README.md` (one paragraph on routes)

**Interfaces:**
- Consumes: the variable and output names from Task 1, verbatim.

- [ ] **Step 1: Add the runbook section**

Insert before `## What P5b still owes`:

````markdown
## Custom domains

comply-web is served at `https://comply.investcross.com` and comply-api at `https://api.comply.investcross.com`, in
dev, through Cloud Run domain mappings (ADR-016). The `run.app` URLs keep working, and the API keeps allowing the
`run.app` web origin. DNS for `investcross.com` is at NameBright and is edited by hand.

Terraform inputs (dev tfvars in `~/.config/comply/dev/`): `web_domain`, `api_domain` and `web_api_origin_use_custom`.
Outputs: `web_public_url` and `api_public_url`.

### First setup

Each GCP, DNS or Identity Platform step needs the user's approval first.

1. **Verify the domain.** In Google Search Console, add the domain property `investcross.com` and add its TXT record
   at NameBright. The Google account that runs `terraform apply` must be a verified owner. Verifying the root covers
   both subdomains.
2. **DNS.** At NameBright, add two CNAME records: `comply` → `ghs.googlehosted.com.` and `api.comply` →
   `ghs.googlehosted.com.`
3. **Identity Platform.** Under Settings → Security → Authorized domains, add `comply.investcross.com`.
4. **Apply A.** Refresh the live images first (`python3 -I ops/dev/live_images.py --project comply-dev-p5b --region
   us-central1`, pasted into dev tfvars). Set `web_domain = "comply.investcross.com"` and
   `api_domain = "api.comply.investcross.com"`, then plan and apply with these targets:
   `-target='module.stack.google_cloud_run_domain_mapping.web' -target='module.stack.google_cloud_run_domain_mapping.api'
   -target=module.stack.module.api -target=module.stack.module.web`. The plan must show two domain mappings created, the API's
   `COMPLY_WEB_ORIGINS` gaining `https://comply.investcross.com`, and nothing else besides any web image change.
5. **Wait for the certificates.** Repeat until both report `Ready` and `CertificateProvisioned` as `True`:
   `gcloud beta run domain-mappings describe --domain <host> --region us-central1 --project comply-dev-p5b`.
   This usually takes 15 to 60 minutes and can take up to 24 hours.
6. **Apply B.** Set `web_api_origin_use_custom = true`, then plan and apply
   `-target=module.stack.module.web -target=module.stack.terraform_data.web_api_origin_check`. The second target
   keeps the check that refuses the switch without `api_domain` in the plan. The plan must change only comply-web's
   `COMPLY_API_ORIGIN`, apart from creating that check.
7. **Check.** Run all of these:
   - `curl -sI https://comply.investcross.com/` returns `200`.
   - `curl -s https://api.comply.investcross.com/livez` returns `200`.
   - `web_check.py`, with a copy of its config whose `web` is `https://comply.investcross.com` and whose `api` is
     `https://api.comply.investcross.com`, prints `pass=True`.
   - Both operators sign in at `https://comply.investcross.com/sign-in`.
   - LinkedIn Post Inspector shows the card for `https://comply.investcross.com/`.

### A certificate that stays unprovisioned

Read the conditions from step 5. The usual causes are:
- A CNAME that is missing or misspelled. Check it with `dig +short CNAME comply.investcross.com`.
- An old A or AAAA record on the same name.
- A domain that is not verified for the applying account.

Fix the cause and wait. The `run.app` URLs work throughout.

### Rollback

1. Set `web_api_origin_use_custom = false` and apply `module.stack.module.web`.
2. Clear `web_domain` and `api_domain` and apply the step 4 targets. This removes the mappings and the extra CORS
   origin.
3. Delete the two CNAMEs at NameBright.

If domain mappings are retired or prove unreliable, put a global external load balancer in front of the services
(ADR-016) and repoint the CNAMEs. The public URLs do not change.
````

In "RGW-5: comply-web and the dev AI run", replace the sentence `give operators only the `web_uri` link.` with
`give operators only the `web_public_url` link (`terraform output web_public_url`).`

- [ ] **Step 2: Write the ADR**

`docs/adr/ADR-016-custom-domains.md`:

```markdown
# ADR-016: Custom domains through Cloud Run domain mappings, with DNS at NameBright

- Status: Accepted (human, 2026-12-20, spec `docs/superpowers/specs/2026-12-20-custom-domain-design.md`)
- Requirements: RGW-TF-01, RGW-WEB-02, RGW-WEB-03
- Extends: ADR-013

## Context
The platform is about to be shown to recruiters and hiring managers. Its only URLs are Cloud Run's generated
`run.app` names, which look unfinished and change if the infrastructure changes. The owner holds `investcross.com` at
NameBright, which also hosts its DNS. Dev scales to zero, and prod has not been created.

## Decision
- `comply.investcross.com` serves comply-web, and `api.comply.investcross.com` serves comply-api.
- Both are attached with Cloud Run domain mappings and Google-managed certificates, behind optional Terraform inputs
  that default to empty.
- DNS stays at NameBright, with two CNAMEs to `ghs.googlehosted.com` entered by hand.
- The API allows both the custom and the `run.app` web origins.
- comply-web switches to the custom API hostname in a separate apply, once that certificate is active.

## Alternatives
- **Global external Application Load Balancer with serverless NEGs.** Production-grade and supports Cloud Armor, but
  costs about $18 a month or more even when idle, and needs much more Terraform. It is the expected design for prod,
  and the upgrade path if domain mappings are retired.
- **Cloudflare DNS and proxy, with a Host-header origin rule.** Free, and adds a CDN, but needs a nameserver migration
  and keeps configuration outside Terraform unless a Cloudflare provider and token are added. Rewriting the Host
  header is also easy to get wrong.

## Consequences
- Domain mappings are a Preview feature, and Google does not recommend them for production. Acceptable for a dev
  showcase; revisit before prod.
- The hostnames are independent of the hosting design: moving to a load balancer or to prod changes only DNS targets.
- Domain verification and the DNS records are manual steps, recorded in the runbook ("Custom domains").
```

- [ ] **Step 3: Update the READMEs**

`platform/README.md`, after the "Not production-ready" paragraph:

```markdown
**Dev URLs.** The dev deployment is at `https://comply.investcross.com` (landing page and operator workbench) and
`https://api.comply.investcross.com` (API). See the runbook's "Custom domains" section and ADR-016.
```

`web/README.md`, after the opening paragraph:

```markdown
`/` is a public landing page with no API or identity calls. Every workbench page (`/drafts…`) needs a session, and
sign-in goes to `/drafts` unless it was opened from a deep link.
```

- [ ] **Step 4: Check the docs build guards**

Run: `./platform/mvnw -B -q -f platform/pom.xml -pl comply-traceability-check -am test`
Expected: PASS, including `ReadmeTruthLabelsTest` and `InfraPolicyTest`.

- [ ] **Step 5: Commit**

```bash
git add docs/runbooks/operations.md docs/adr/ADR-016-custom-domains.md platform/README.md web/README.md
git commit -m "Document the custom domains: runbook section, ADR-016 and README links"
```

---

### Task 6: Open the PR, then roll out to dev (user-gated)

Nothing in this task runs without the user's explicit approval for that step. Merging into `platform` makes CI deploy
the API, worker and ingestion images to dev (ADR-015). comply-web is deployed by hand.

- [ ] **Step 1: Run the full verification**

Run: `./platform/mvnw -B -f platform/pom.xml verify` and `cd web && npm run lint && npm test && npm run e2e`.
Expected: BUILD SUCCESS and every test passing. Record the counts.

- [ ] **Step 2: Ask to push `custom-domain` and open a PR into `platform`.** Use `gh pr create --base platform`. After
  approval, wait until the required checks (`build`, `web`, `web-journey`) are green, then ask the user to merge.
- [ ] **Step 3: The user verifies the domain and adds the DNS records** (runbook, "First setup", steps 1 and 2). Check
  with `dig +short CNAME comply.investcross.com` and `dig +short CNAME api.comply.investcross.com`: each must print
  `ghs.googlehosted.com.`
- [ ] **Step 4: Ask to add `comply.investcross.com` to Identity Platform's authorized domains** (step 3).
- [ ] **Step 5: Build and push comply-web from the merged `platform` head** (runbook, "RGW-5", web image), and put its
  digest in dev tfvars.
- [ ] **Step 6: Ask for approval of apply A**, showing the targeted plan. Apply only after approval.
- [ ] **Step 7: Poll the domain mappings** until both certificates are provisioned (step 5).
- [ ] **Step 8: Ask for approval of apply B**, showing its plan. Apply only after approval.
- [ ] **Step 9: Run the checks in step 7 of "First setup"** and record the results in
  `docs/superpowers/evidence/custom-domain-rollout.md`: commands, outputs, the time, and the revision names.
  Commit it on a follow-up branch with a PR into `platform`.
