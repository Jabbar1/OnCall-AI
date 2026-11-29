# Current consistency review
The single-module layout and optional Compose setup follow the user's amendment
to V1.1 (ADR-014). HLD, LLD, AGENTS, backlog, testing, deployment and M1 prompt
now describe package boundaries and root Gradle tasks. Historical ADRs/reviews
and progress entries retain their original scope with superseding notes.

Existing Slack alerts, deny precedence, polling/query separation, discard after
revocation, UTC persistence and MOCK-only safety remain requirements. No new
live integration was introduced. Liquibase changeset identifiers and resource
paths are unchanged despite moving source into the root src tree.

Both original ZIPs are available locally; V1.1's reconstruction caveat is
preserved in CHANGELOG.md. Executed build, MySQL and startup evidence is in
PROGRESS.md; full M1 and human/company approval remain pending.
