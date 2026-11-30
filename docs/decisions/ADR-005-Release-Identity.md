# ADR-005: ECS deployment truth
Status: proposed V1.1 baseline; implementation review pending

## Context
Jenkins build plus manual ECS deploy

## Decision
Immutable digest to full SHA/build; reconcile events

## Consequences/alternatives
Unknown mapping abstains; tags not proof.

## M6 synthetic release correlation

Store Jenkins build identity and complete ECS running-task snapshots by
application and client. A build requires a SHA-256 image digest and a full
commit SHA. An existing identity can be replayed, but cannot be reassigned.
Order snapshots by observed time, with reconciliation winning equal-time
ties. Repeated snapshots of the same running digest set do not move its
recorded transition time.

Keep one authoritative observation per instant before applying the history
limit. When all observations in a full history window share the current
digest set, the transition time is unknown.

Mixed or unidentified running versions suppress code attribution. A
separately gated mock GitHub binding can provide synthetic diff metadata for
two identified deployments. Pre/post health reports only authorized complete
hourly observations and does not attribute a change in health to the release.
