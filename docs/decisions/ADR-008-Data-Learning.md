# ADR-008: Verified knowledge
Status: proposed V1.1 baseline; implementation review pending

## Context
Learn without training on secrets

## Decision
Scoped sanitized evidence, fingerprints, baselines, human-approved memory

## Consequences/alternatives
No raw log duplication or fine-tuning.

## M7 mock verified resolution

Record a human-approved resolution category and verifier only after
acknowledgement. Require an evidence event in the same application, client,
incident fingerprint and time bucket. The resulting scoped knowledge record
contains controlled metadata and an event reference. It does not copy raw
evidence or train a model.
