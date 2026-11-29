# ADR-001: Single deployment
Status: proposed V1.1 baseline; implementation review pending

## Context
Monitor 10–30 apps without distributed complexity

## Decision
Five Gradle modules with pure ports, app composition; extract only if justified

## Consequences/alternatives
Separate agent services deferred.

## User-requested amendment (2026-11-25)
Five Gradle modules are superseded by one Gradle module with package boundaries; see ADR-014. One deployable is unchanged.
