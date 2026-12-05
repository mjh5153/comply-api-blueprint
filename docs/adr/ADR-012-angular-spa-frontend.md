# ADR-012: Angular single-page app for the operator frontend

- Status: Proposed (RGW, 2026-12-05; human chose Angular in conversation, pending Gate A)
- Requirements: RGW-WEB-01, RGW-WEB-02, RGW-UX-02

## Context
Comply has no frontend. The Rule Governance Workbench (spec `2026-12-05-rgw-rule-governance-workbench-design.md`) is a
workflow-heavy operator tool: lists, a two-panel evidence workbench, forms with reason codes, and confirmation
dialogs. The API authenticates with Identity Platform ID tokens sent as bearer tokens (ADR-004).

## Options
1. **Angular SPA** (standalone components, Signals, Router, HttpClient, Angular Material/CDK). Router, forms, HTTP,
   testing and an accessible component kit come from one maintained set. Larger framework, more conventions.
2. **React SPA** (Vite, React Router, TanStack Query, an accessible component library). Smaller core; the app must
   choose and keep several libraries in step.
3. **Server-rendered pages from the API** (Thymeleaf plus htmx). Fewest moving parts, but the browser would need a
   cookie session and CSRF protection beside today's bearer tokens, a second authentication mechanism, and HTML
   rendering would move into the API module.

## Decision
Option 1. It reuses bearer-token sign-in unchanged, gives one supported set of libraries for a forms-and-workflow
app, and matches the maintainer's experience. No global state library, no SSR, no microfrontends, one component
library (Angular Material/CDK). Versions are pinned from the official release pages when RGW-2 is planned.

## Consequences
A Node toolchain enters the repo under `web/`, outside the Maven reactor, with its own CI job. Rendering uses Angular's
escaping only; `innerHTML` bindings and `bypassSecurityTrust*` are banned by lint. The API client is generated from
the committed OpenAPI file.
