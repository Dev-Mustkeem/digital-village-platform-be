# Digital Village Backend

Java 21 and Spring Boot 4.2.1 foundation for the Digital Village modular monolith. This stage provides infrastructure and engineering conventions only; it does not implement business functionality or domain tables.

## Technology baseline

- Java 21
- Spring Boot 4.2.1 and Spring Framework 7.x
- Maven Wrapper 3.10.2
- Remote PostgreSQL development database
- Spring Data JPA, Spring Security, Flyway, Actuator, and JUnit 5

Redis and Kafka are intentionally absent until an approved ADR identifies a measured requirement.

## Local startup

The application reads the remote development database settings from the ignored `src/main/resources/application.yml`.

```bash
./mvnw spring-boot:run
```

Verify health:

```bash
curl --fail http://localhost:8080/actuator/health
curl --fail http://localhost:8080/actuator/health/readiness
```

## Tests

Unit and architecture tests:

```bash
./mvnw test
```

Remote PostgreSQL integration tests:

```bash
./mvnw verify -Premote-integration
```

## Documentation

- [Architecture overview](docs/01-architecture/architecture-overview.md)
- [Module boundaries](docs/01-architecture/module-boundaries.md)
- [Stage 2 Identity and Geography matrix](docs/02-domain/identity-geography-permission-scope-matrix.md)
- [Stage 2 first-admin bootstrap ADR](docs/01-architecture/adr/ADR-0008-first-admin-bootstrap.md)
- [Stage 2 ERD and data dictionary](docs/02-domain/identity-geography-erd.md)
- [Stage 2 JWT authentication flow](docs/03-api/authentication.md)
- [Stage 2 Village read API contract](docs/03-api/geography-read-village.md)
- [Scoped geography list API contracts](docs/03-api/geography-lists.md)
- [Geography creation handover](docs/07-handover/geography-creation.md)
- [Stage 2 Village read handover](docs/07-handover/stage-2-village-read.md)
- [Administrator provisioning and login handover](docs/07-handover/administrator-activation.md)
- [District administrator delegation API](docs/03-api/district-admin-provisioning.md)
- [State administrator delegation API](docs/03-api/state-admin-provisioning.md)
- [Stage 3 Provider Management handover](docs/07-handover/provider-management.md)
- [Stage 3 Service Catalog handover](docs/07-handover/service-catalog.md)
- [Stage 3 Service Assignment handover](docs/07-handover/state-service-assignment.md)
- [District Service Assignment API](docs/03-api/district-service-assignment.md)
- [Taluka Service Assignment API](docs/03-api/taluka-service-assignment.md)
- [Village Service Assignment API](docs/03-api/village-service-assignment.md)
- [Service Assignment Lifecycle API](docs/03-api/service-assignment-lifecycle.md)
- [Stage 4 Asset Registry handover](docs/07-handover/asset-registry.md)
- [Stage 4 KPI definitions handover](docs/07-handover/kpi-definitions.md)
- [Stage 5 KPI ingestion handover](docs/07-handover/kpi-ingestion.md)
- [Provider workspace handover](docs/07-handover/provider-workspace.md)
- [Stage 6 Citizen access and Village discovery handover](docs/07-handover/citizen-access-and-discovery.md)
- [Taluka and Village administrator delegation APIs](docs/03-api/taluka-village-admin-provisioning.md)
- [Satnavari development seed](docs/05-operations/seed-satnavari.md)
- [Local development](docs/05-operations/local-development.md)
- [Environment variables](docs/05-operations/environment-variables.md)
- [Database migrations](docs/05-operations/database-migrations.md)
- [API conventions](docs/03-api/api-conventions.md)
- [Test strategy](docs/06-testing/test-strategy.md)
- [Documentation workflow for handover](docs/07-handover/documentation-workflow.md)
