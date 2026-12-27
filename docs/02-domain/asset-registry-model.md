# Asset Registry Data Model

```mermaid
erDiagram
    PROVIDER ||--o{ CATALOG_SERVICE : owns
    CATALOG_SERVICE ||--o{ ASSET : supplies
    VILLAGE ||--o{ ASSET : places
    ASSET ||--|| ASSET_REGISTRATION_EVENT : records_registration
    VILLAGE_SERVICE_ASSIGNMENT ||--o{ ASSET_REGISTRATION_EVENT : establishes_coverage
```

| Asset field | Meaning |
| --- | --- |
| `id` | Internal UUID assigned by the registry |
| `provider_id`, `service_id` | Composite foreign key to the owning Catalog service |
| `village_id` | Required primary Village. Ancestor geography is derived from the Village |
| `external_asset_code` | Trimmed, case-sensitive code unique by provider and service |
| `name` | Operational display name |
| `category` | Provider-defined classification code |
| `status` | `ACTIVE` at registration |

The `asset_registration_event` table records the unique registration event per asset, the qualifying Village assignment UUID, actor UUID, occurrence time, and correlation ID. The Village assignment identifies the coverage accepted at registration. Later access and ingestion should evaluate current coverage. See [ADR-0016](../01-architecture/adr/ADR-0016-village-asset-registration.md).
