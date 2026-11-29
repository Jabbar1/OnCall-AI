# V1.1 changes (supersedes V1.0 design baseline)
- Consolidate initial Gradle project into five modules; persistence/admin/security adapters in app, operations/intelligence in core. Implement AI adapter at M5.
- Introduce IntelligenceProvider with language-neutral versioned JSON DTOs; future Python adapter is optional, not a new service now.
- Use server-rendered admin UI as default proposal; prioritize thin end-to-end Slack/Splunk investigation before broader integrations.
- Preserve Gradle/MySQL, application-level toggles, existing Slack alert pipeline, ECS deployment truth, scoped evidence and read-only production posture.
- Keep M1–M8 identifiers; revise acceptance criteria and prompts for simplified modules. No implementation status advanced.

Source limitation: original ZIP was not retrievable in this session. This is a self-contained reconstruction of the V1.0 design from the conversation and visible prior generation content, incorporating the agreed V1.1 changes; not a byte-for-byte patch of the archive. If you have local edits to V1.0, compare before replacing.
