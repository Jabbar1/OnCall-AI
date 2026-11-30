# ADR-011: Minimal UI
Status: implemented for the local M2 admin UI. Enterprise UI standards remain open.

## Context
Internal demo and low maintenance

## Decision
Render local administration pages with Thymeleaf, using the version managed
by the pinned Spring Boot BOM. Use a local stylesheet and standard HTML
forms. Serve the UI in the existing Spring Boot process and reuse the
application and connector registries and their audited MySQL transactions.
The REST and browser adapters share the scope-aware policy inspection,
connector test and audit queries.

## Consequences/alternatives
The opt-in browser session authenticates with the existing local admin
credential and the same environment scope as REST. Use session rotation,
HTTP-only SameSite cookies and form CSRF tokens. REST continues to use a
bearer header. Access remains restricted to the local MOCK runtime.
