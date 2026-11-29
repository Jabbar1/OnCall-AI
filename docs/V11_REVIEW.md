# V1.1 review and integration — 2026-11-25

V1.1 is a reconstructed design baseline, not a source patch; its CHANGELOG says
so explicitly. Compared its requirements against the local V1.0 kit and first
implementation rather than replacing the implementation status with "not started".
Both original ZIPs remain unchanged. The pre-update local documents and retired
module directories were preserved at /private/tmp/qcs-pre-v11-ua0vpd7j.

Adopted changes:
- Five Gradle modules; app owns persistence/web/security/scheduling adapters.
- SDK-independent IntelligenceProvider and versioned JSON contracts planned for
  M1-10/M5; no Spring AI or Python runtime introduced in this increment.
- Server-rendered admin proposal and deterministic Slack/Splunk-first sequence.
- Updated backlog, specifications, prompts, synthetic examples and design ADRs.

Conflicts resolved:
- Explicit user choice of Liquibase overrides both kits' Flyway wording; active
  specs/prompts now say Liquibase. ADR-013 records the decision.
- V1.1 reuses ADR-010, which was already assigned locally to build setup. Renamed
  the local build ADR to ADR-012, retaining V1.1 ADR-010/011 unchanged.
- V1.1 renamed ADR-008; retained its new name and archived the older duplicate.
- V1.1 backlog/progress reset implementation status. Retained verified historical
  work and updated current status separately; no full M1 completion claim.

The earlier polling/query separation, deny precedence, discard-after-revoke,
unknown telemetry, client scope and independent existing alert pipeline remain
requirements. No contradictory relaxation was found in the reviewed V1.1 design.
Tests in this increment cover database behavior only, not those future policies.

A neighboring app (malipo-rpps-gateway) was inspected read-only for Liquibase
Gradle/XML resource conventions. No neighboring source was changed, and its
business migrations, secrets or application configuration were not imported.
