# ADR-0013 Provider Onboarding and Ownership

- Status: Accepted for admin-led onboarding and ownership at activation. Registration and contact shape adopted for the first slice.
- Related requirements: FR-002 and FR-008
- Decision owner: Digital Village product and technical owner

## Decision

Use a server-generated UUID as the stable Provider ID. Detect duplicate organization registrations by the normalized pair `registrationAuthority` and `registrationNumber`. The authority is a namespaced code identifying the issuing register. The registration number comes from that register. Trim and uppercase both before applying a database unique constraint. The same number may appear in different registers. The number is evidence for human verification. This slice makes no registry calls.

Capture legal name, operational contact name and email, and optional international phone. Store the nominated owner's login email separately. Contact details grant no access. Do not use contact email, company name, phone, or geography as the provider identity.

An explicit global `super_admin` grant can onboard a `PENDING_VERIFICATION` provider. The same global role can activate the provider after verifying its registration. Activation provisions a new provider-scoped `service_owner` account, writes the scope grant, changes the status to `ACTIVE`, and records the verifying actor in one transaction. An existing owner email causes a conflict and leaves the provider pending. The generated temporary password is disclosed once and must be changed before login.

Identity & Access owns the account and provider grants. Provider owns organization data, lifecycle, and audit. A coordinator composes their contracts. The owner can read only their active provider; a mismatched scope receives the same 404 as a missing provider. Geography grants do not confer provider access.

## Rollout

V10 adds provider-owned tables and an Identity-owned provider grant table. The grant references the provider UUID in the shared PostgreSQL deployment. Provider suspension, closure, owner transfer, public onboarding, service revisions, and service assignments remain separate steps.
