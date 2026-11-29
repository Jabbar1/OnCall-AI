# ADR-002: Office stack
Status: proposed V1.1 baseline; implementation review pending

## Context
Gradle/MySQL confirmed

## Decision
Java/Spring Boot, Gradle wrapper, Flyway, MySQL full-text

## Consequences/alternatives
Maven/PostgreSQL/vector DB superseded.

## User-requested amendment (2026-11-25)
The Flyway choice above is superseded by Liquibase; see ADR-013. Gradle/MySQL remain unchanged.
