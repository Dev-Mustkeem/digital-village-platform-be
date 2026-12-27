# KPI Ingestion Data Model

```mermaid
erDiagram
    CATALOG_SERVICE ||--o{ INTEGRATION_API_KEY : scopes
    INTEGRATION_API_KEY ||--o{ INTEGRATION_API_KEY_EVENT : audits
    INTEGRATION_API_KEY ||--o{ KPI_INGESTION_RECEIPT : authenticates
    ASSET ||--o{ KPI_INGESTION_RECEIPT : identifies
    KPI_INGESTION_RECEIPT ||--|{ KPI_READING : contains
    KPI_DEFINITION_VERSION ||--o{ KPI_READING : specifies
    KPI_INGESTION_RECEIPT ||--|| KPI_INGESTION_OUTBOX : publishes
```

The receipt stores verified provider, service, asset, Village and credential references, the provider-service retry key, its request fingerprint, and observation and acceptance times. The composite asset and credential foreign keys enforce ownership of the receipt. Each reading stores a scalar JSONB value, the unit from its effective schema and an immutable version UUID. Resolve observation time, acceptance time and geography through the receipt. The outbox row references a committed receipt and carries no credential or raw key.

The rate table maintains one fixed-window counter per provider and service. Key audit events retain the actor, safe operational reason and correlation ID. Ingestion rejection logs contain a diagnostic code and correlation ID. No external service or broker is needed for receipt and outbox persistence. V20 indexes receipts by provider, service, asset and observation time for the [latest KPI dashboard](../01-architecture/adr/ADR-0019-provider-kpi-dashboard.md). Retention, publishing and aggregation policies remain separate. See [ADR-0018](../01-architecture/adr/ADR-0018-kpi-ingestion.md).
