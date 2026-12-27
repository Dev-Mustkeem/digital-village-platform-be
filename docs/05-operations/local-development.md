# Local Development

## Prerequisites

- JDK 21
- Network access to the remote development PostgreSQL instance

The Maven Wrapper provides Maven.

## Start

```bash
./mvnw spring-boot:run
```

## Verify

```bash
curl --fail http://localhost:8080/actuator/health
curl --fail http://localhost:8080/actuator/health/liveness
curl --fail http://localhost:8080/actuator/health/readiness
```

All non-health routes are expected to return HTTP 401 until authentication is implemented.

Keep the credential-bearing `src/main/resources/application.yml` out of source control. Build artifacts from this workspace may contain that file. Keep them local.
