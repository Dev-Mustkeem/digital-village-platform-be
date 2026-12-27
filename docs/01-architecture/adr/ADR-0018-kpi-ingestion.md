# ADR-0018 Scoped and Idempotent KPI Ingestion

- Status — Accepted for the first Stage 5 ingestion slice
- Related requirements — FR-006, FR-007 and FR-008

An active provider owner issues credentials for one service with permission `integration.key.manage`. Identity generates a random 256-bit key with a public lookup UUID and stores only its SHA-256 fingerprint. An API key carries only the `kpi.ingest` integration scope. The integration routes accept it through `Authorization: ApiKey …`. Owner operations continue to use JWTs. Creating a replacement before revocation provides a controlled overlap. Issuance and revocation are audited.

The first contract accepts one asset observation per request, with up to 100 KPI values. Credential claims and Asset Registry determine provider, service, asset and Village. The coordinator checks live provider and credential state, active Village coverage and approved service revision. A reading uses the KPI version effective at its observation time, including the version's unit, required flag, type and validation rules. New observations have a seven-day late window and five minutes of forward clock tolerance. Corrected observations use a new key. Batch ingestion, late-data overrides and correction workflows remain open.

The unique retry scope is provider, service and client idempotency key. The server fingerprints the validated envelope shape after canonicalizing time, numeric representation, KPI codes and object order. The original acceptance can be replayed using a replacement key, even after asset eligibility changes. Current provider and key eligibility still applies. A different payload under an accepted key conflicts.

V19 stores the receipt, immutable typed JSONB reading rows bound to immutable KPI version UUIDs, and one outbox event in the same PostgreSQL transaction. Publication and downstream aggregation are separate work. The provider-service rate window is PostgreSQL-backed and shared across active keys and receipt lookups. The first limit is 120 requests per UTC minute. See the [handover](../../07-handover/kpi-ingestion.md).
