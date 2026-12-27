# ADR-0019 Provider Asset KPI Dashboard

- Status — Accepted for Stage 5
- Related requirements — FR-007 and FR-008

An active provider owner with `kpi.read.latest` can read the latest accepted observation for each KPI on an active asset registered to that provider and service. The read uses provider-owner bearer authentication. The route, asset lookup and receipt query enforce the same provider and service. Out-of-scope resources return concealed lookup errors. A suspended Village assignment stops ingestion while the provider owner retains access to accepted history.

The query selects one observation per stable KPI definition across versions within a database-clock window starting 30 days ago and ending five minutes ahead, matching ingestion's future clock tolerance. It orders by observation time first, ingestion time second and receipt UUID as the final deterministic tie-breaker. The response includes the original typed value, unit, observation and ingestion times, and the version UUID and number used at acceptance. It does not reinterpret historical data using the current definition.

The read queries committed readings and receipts directly. V20 adds the provider-service-asset-time receipt index and grants the dashboard permission to service owners. Dashboard reads require no publication consumer. See the [ingestion and dashboard handover](../../07-handover/kpi-ingestion.md#read-latest-kpi-values-for-an-asset).
