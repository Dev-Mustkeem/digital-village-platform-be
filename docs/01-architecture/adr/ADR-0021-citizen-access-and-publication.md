# ADR-0021 Citizen Access and Village Service Publication

- Status — Accepted for the first Stage 6 slice
- Related requirements — FR-001, FR-008, FR-009 and the discovery precondition of FR-010

Visitors can anonymously search active Villages and read explicitly published service offerings for a Village. Public reads use an allowlisted projection of Village identifiers and geographic display names, and service assignment UUID, public name, summary and booking readiness. Existing assignments begin unpublished. A global super admin with `citizen.service.publish` supplies the public description and publication policy for each Village assignment. This step is independent of Catalog approval, and publication changes are audited.

Public visibility requires an active provider, an approved pinned Catalog revision, and an active Village and assignment chain from State through Village. The Citizen-owned SQL view defines the shared read projection across these existing module contracts without granting access to internal asset, contact, KPI, or credential fields. Writes to source records remain within each owning module.

Citizen accounts self-register with a full name, email, phone, password, and selected Village. Identity stores unique normalized email and phone login aliases in the citizen namespace. Citizen owns the full name and Village preference. Self-enrollment grants only citizen self access. Sessions reuse the short-lived access tokens and rotating refresh tokens. Contact values are self-declared and contact verification remains a separate policy.

V23 preserves pre-existing citizen accounts, passwords, sessions and selected Villages. A citizen who previously used a username can prove control with the existing password and complete contact registration once. After that upgrade, login uses email or phone. Full names and contact identifiers appear only in a citizen's own profile and registration responses.

A booking precheck requires the signed-in citizen's selected Village to match the public offering. The offering must allow booking and retain at least one active registered asset for the service in that Village. The precheck evaluates live data and takes no slot lock. The appointment workflow will recheck this policy at booking time and add slot availability and any service-specific eligibility. Residence or contact verification, citizen account recovery and production signup controls remain open. A selected Village records a preference.
