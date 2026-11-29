# Codex task: M1-FOUNDATION
Read AGENTS.md, README.md, BACKLOG.md, PROGRESS.md and relevant docs/ADRs. Inspect repo/git status first; plan then implement only this milestone in small testable increments.

M1-01–11: one Gradle module with package boundaries; pure API ports, core, mock connectors, mock AI, app composition/persistence/security/web. Generate wrapper and Compose, Liquibase, registry, profiles, instances/bindings, runtime feature resolution, REST, audit, event/outbox schema. Verify T01–T05 and applicable T14/T10. Two apps share mock Grafana; disable A polling, B continues, full binding disable blocks query. No Spring AI SDK/live calls yet.

Run actual tests, report failures/skips, update progress only with verified evidence. Document decisions, limitations and security impact. No push/merge/deploy, real data or later milestone work. If blocked, deliver mock-safe portions and report blockers.
