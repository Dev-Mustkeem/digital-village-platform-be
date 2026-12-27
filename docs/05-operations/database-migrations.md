# Database Migrations

Flyway is the only supported schema-mutation mechanism. Hibernate uses `ddl-auto: validate` and must not create or update schema objects.

## Conventions

- Store migrations in `src/main/resources/db/migration`.
- Use `V<version>__<description>.sql` for versioned migrations.
- Never edit an applied migration; add a forward migration.
- A migration that creates domain objects must identify the owning module in its description and review.
- Do not create tables before their entities, invariants, constraints, retention, and ownership are approved.

`V1__foundation_baseline.sql` intentionally creates no domain objects. It verifies Flyway discovery and clean-database execution while avoiding speculative schema.
