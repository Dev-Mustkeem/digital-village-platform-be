# Test Strategy

## Unit tests

Use JUnit 5.14.3 for deterministic tests of isolated behavior. Spring Boot 4.2.1 manages JUnit 6 by default, so Maven explicitly pins the supported JUnit 5 maintenance line required by this project. Unit tests must not require Spring or a database unless the behavior is framework integration.

## Architecture tests

`ModuleBoundaryTest` scans Java imports and rejects direct dependencies between domain modules. Shared technical primitives are allowed; business logic in `shared` is not.

## Integration tests

The opt-in Maven integration profile uses the remote development PostgreSQL database configured in `application.yml`. Use it only with a development database where Flyway may apply migrations. This Maven profile selects JUnit 6.1.3 because the Spring Framework 7.1.1 test extension requires JUnit 6 APIs. The default unit test command uses JUnit 5.14.3.

The initial suite verifies:

- application context startup;
- PostgreSQL query execution;
- Flyway foundation migration execution;
- aggregate health and readiness endpoints;
- deny-by-default security behavior; and
- correlation ID propagation.

## Command

```bash
./mvnw test
```

```bash
./mvnw verify -Premote-integration
```

Invalid or missing remote credentials are an environment failure and must not be treated as a passing or skipped PostgreSQL integration test.
