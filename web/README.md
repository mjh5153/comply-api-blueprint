# comply-web

The operator workspace for Comply (Rule Governance Workbench). Angular 22, served by unprivileged nginx.
Design: `docs/superpowers/specs/2026-12-05-rgw-rule-governance-workbench-design.md`.

`/` is a public landing page with no API or identity calls. Every workbench page (`/drafts…`) needs a session, and
sign-in goes to `/drafts` unless it was opened from a deep link.

Run from the repository root with `npm --prefix web <script>` (Node from `.nvmrc`):

| Script | What it does |
|---|---|
| `ci` | Install exactly what `package-lock.json` pins |
| `run api:generate` | Regenerate `src/app/core/api/generated` from `platform/comply-api/src/main/resources/openapi/admin-catalog.yaml` |
| `run api:check` | Fail if the generated types are out of date |
| `run lint` / `run lint:rules` | Lint the app; prove the raw-HTML lint rules still fire on `lint-fixtures/` |
| `test` | Unit tests (Vitest through `ng test`) |
| `run build` | Production build into `dist/web/browser` |
| `run e2e:image` / `run e2e` | Build the nginx image `comply-web:e2e`; run Playwright against it with every network call faked |
| `run e2e:journey` | Run the review journey against the real API, with Google sign-in mocked and an axe scan of each screen. Build the image first, and start the API from the repository root with `./platform/mvnw -B -f platform/pom.xml -pl comply-api -am -Pcomply-journey test-compile -DskipTests` (needs Docker; serves 127.0.0.1:8092 and seeds on 127.0.0.1:8093) |

The image needs `COMPLY_API_ORIGIN`, `COMPLY_FIREBASE_API_KEY` and `COMPLY_OPERATOR_TENANT_ID`; it refuses to start
without them. Nothing in this folder holds a real key or tenant.
