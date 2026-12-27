# ADR-0020 Provider Inventory Reads

- Status — Accepted for the provider onboarding and operations workflow
- Related requirements — FR-002, FR-003, FR-004, FR-006 and FR-008

An active provider owner can discover their Catalog services and revisions, assigned Villages, registered assets, integration key metadata, and recent accepted ingestion receipts. Identity grants `service.read`, `asset.read`, `integration.key.read`, and `kpi.receipt.read` to the explicit service owner role. These routes use the portal bearer token. Operations verifies the owner grant and Provider activity, and Catalog verifies service ownership before domain reads. Out-of-scope resources remain concealed.

Asset and service detail reuse the existing response types. Service Assignment supplies assigned Villages and parent activity. Geography adds names and geography activity for those Village IDs. The response includes both the assignment status and an `activeCoverage` flag so owners can find Village UUIDs for registration and distinguish suspended coverage.

The key listing queries only selected operational fields. It shows public key ID, scope operation, lifecycle status, expiry, and last use. Secret material is returned only at issuance. The receipt listing exposes accepted receipt metadata over a 30-day window based on acceptance time. The integration receipt endpoint continues to use API-key authorization for machine clients.

List routes use bounded offset pagination and deterministic order. V21 adds indexes for service-level key and receipt lists. API key issuance, revocation, asset registration, and ingestion keep their existing contracts. See the [provider workspace handover](../../07-handover/provider-workspace.md).
