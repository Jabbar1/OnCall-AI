# ADR-010: Language-independent contract
Status: implemented for M5 MOCK acceptance. Live client activation requires office approval.

## Context
Future Python possible

## Decision
Java IntelligenceProvider and versioned JSON DTOs, Spring AI at M5

Pin Spring AI OpenAI 1.1.8 behind the provider port in the existing Gradle
module. Use the Spring Boot 3.5-compatible line. Do not add a model starter
or create a live client in the application configuration. Default composition
uses the deterministic mock. The Spring adapter is exercised with a test chat
model. [Spring AI release and compatibility notes](https://spring.io/blog/2026/06/12/spring-ai-1-1-8-1-0-9-avaialble-now/)

## Consequences/alternatives
No remote service until separately justified; same policy gate.
