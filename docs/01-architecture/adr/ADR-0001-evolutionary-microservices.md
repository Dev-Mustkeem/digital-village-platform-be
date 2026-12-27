# ADR-0001 Evolutionary Microservices Architecture

- Status: Accepted
- Date: 2026-12-26
- Related requirements: All backend capabilities

## Context

The platform must support growth without imposing distributed-system operations on the initial delivery. Initial engineering capacity and workload evidence do not justify independently deployed services.

## Decision

Build the first release as a Java 21 and Spring Boot modular monolith. Enforce module ownership of domain logic, persistence, and tables. Extract a module only when measured scaling, availability, security, ownership, or deployment requirements justify the cost.

## Alternatives considered

1. Unstructured monolith: rejected because it prevents reliable ownership and future extraction.
2. Microservices from day one: rejected because the operational cost is not justified by current evidence.

## Consequences

The initial system has one deployment and one PostgreSQL service while retaining explicit domain boundaries. Extraction later requires network contracts, independent data ownership, distributed observability, and failure handling.

## Revisit trigger

Revisit when representative load tests or production telemetry demonstrate a module-specific scaling, availability, security, ownership, or release-cadence constraint.
