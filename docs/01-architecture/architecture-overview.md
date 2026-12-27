# Architecture Overview

## Accepted approach

Digital Village uses an Evolutionary Microservices Architecture. The initial deployment is one Spring Boot modular monolith. A module may become an independently deployed service only after an approved ADR records measurable scaling, availability, security, ownership, or deployment evidence.

The user-approved technology baseline supersedes the blueprint's earlier Spring Boot 3.x reference: this foundation uses Java 21, Spring Boot 4.2.1, and Spring Framework 7.1.1.

## Deployment shape

The initial system is one stateless HTTP application connected to the remote development PostgreSQL database. Flyway exclusively controls schema evolution. Actuator exposes liveness and database-backed readiness probes.

Redis and Kafka are not part of this foundation. Their addition requires a separate accepted ADR identifying the use case, ownership, failure behavior, observability, and operational cost.

## Module boundaries

The application reserves packages for identity access, geography, provider, service catalog, service assignment, asset, KPI, citizen, appointment, grievance, SLA, notification, reporting, and audit. No package contains business implementation at this stage.

Each future module owns its domain logic, application services, persistence, and tables. Cross-module access must use explicit public contracts. Direct imports of another domain module's internals, repository access, and cross-module table writes are forbidden.

## Cross-cutting foundation

- Standard API error envelopes with stable codes, correlation identifiers, and field errors.
- Deny-by-default stateless Spring Security configuration; only health probes are anonymous.
- Structured Logstash JSON output with correlation ID stored in MDC.
- Remote PostgreSQL integration tests; H2 and containerized databases are not used.
- Source-level architecture test that rejects direct imports between domain modules.
