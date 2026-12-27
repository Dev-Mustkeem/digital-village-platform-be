# ADR-0002 Foundation Technology and Infrastructure Scope

- Status: Accepted
- Date: 2026-12-26
- Related requirements: Engineering foundation

## Context

The backend requires a reproducible foundation without speculative business schema or premature distributed infrastructure.

## Decision

Use Java 21, Spring Boot 4.2.1, Spring Framework 7.x, Maven, remote PostgreSQL, Spring Data JPA, Spring Security, Flyway, Actuator, and JUnit 5.

Use an empty versioned Flyway foundation migration so clean-database migration execution is verified without creating speculative domain tables. Use Spring Boot dependency management for all framework and test dependency versions.

Do not add Redis or Kafka. Either technology requires an accepted ADR based on a concrete use case and operational design.

## Alternatives considered

1. H2 integration tests: rejected because database behavior must be verified against PostgreSQL.
2. Containerized PostgreSQL: rejected by the development environment policy; integration tests use the configured remote development database.
3. Initial domain schema: rejected because normalization and business rules are not approved for implementation.
4. Redis and Kafka in the foundation: rejected because no approved foundation-stage requirement justifies them.

## Consequences

Local development and integration tests require network access to the remote development database. The first migration creates only Flyway metadata. Security denies application routes until authentication is deliberately implemented.

## Revisit trigger

Revisit when an approved feature requires a domain migration, authentication mechanism, cache, rate limiter, or durable asynchronous workflow.
