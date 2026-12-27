# KPI Definition Data Model

```mermaid
erDiagram
    CATALOG_SERVICE ||--o{ KPI_DEFINITION : defines
    KPI_DEFINITION ||--|{ KPI_DEFINITION_VERSION : versions
    KPI_DEFINITION_VERSION ||--|{ KPI_DEFINITION_EVENT : records
```

| Table | Identity and constraints |
| --- | --- |
| `kpi_definition` | UUID, owning service foreign key, and stable normalized code unique per service |
| `kpi_definition_version` | UUID, definition foreign key, increasing version number, immutable `schema_content` JSONB, workflow status and optional effective start |
| `kpi_definition_event` | Version foreign key, actor, event type, timestamp and correlation ID. At most one event per version and action |

The schema records the display name, value type, unit, required flag, sensitivity, validation bounds, and aggregation settings. Approved versions have an effective start. At any instant, the effective schema is the approved version with the greatest start at or before that instant. Its period ends when the next approved version takes effect. Drafts and submissions have no effective start. The approved effective-time index supports that lookup.

`INTERNAL`, `RESTRICTED`, and `PUBLIC` classify metadata for later authorization decisions. Registry reads currently stay limited to the service owner and global reviewer. Future readings should reference the immutable version UUID. See [ADR-0017](../01-architecture/adr/ADR-0017-kpi-definition-versions.md).
