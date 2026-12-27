# Identity and Geography Permission and Scope Matrix

**Status:** Stage 2 design draft. Resolve the open decisions before implementing the affected policies, APIs, or migrations.

**Source:** Digital Village Backend Architecture Blueprint v1.1, §§3.3–3.4, 4.5, 5.1–5.3, 10 and 18. Related requirements are FR-001 (geography), FR-008 (RBAC and scope), and FR-009 (citizen access).

## Scope hierarchy

`State → District → Taluka → Village` is the canonical hierarchy. Each district, taluka, and village has one parent. Geography owns the hierarchy and resolves ancestry from stored relationships. Identity & Access owns accounts, sessions, role mappings and scope grants. Division is outside the approved hierarchy.

A read grant covers the assigned node and the descendant levels allowed by the permission. Ancestors, siblings, and unrelated branches are outside that grant. Writes require their own permission and target check. Provider and service grants are distinct from geographic grants.

## Role matrix

The first read is limited to active, in-scope records. A dash means this draft grants no operation.

| Role | Scope anchor | Administrative geography reads | Geography writes | Identity administration |
|---|---|---|---|---|
| `super_admin` | Explicit global grant | All hierarchy levels | Create all four levels with `geography.create`. Lifecycle rules remain open | Platform governance |
| `state_admin` | Assigned State | State and its Districts, Talukas and Villages | — | Create District admins within the assigned State |
| `district_admin` | Assigned District | District and its Talukas and Villages | — | Create Taluka admins within the assigned District |
| `taluka_admin` | Assigned Taluka | Taluka and its Villages | — | Create Village admins within the assigned Taluka |
| `village_admin` | One or more explicitly assigned Villages | Assigned Villages | — | Village user management subject to approved target roles and actions |
| `service_owner` | Own Provider and authorized Services | — | — | Provider users and operators under a separate provider grant. Outside the first geography slice |
| `service_operator` | Assigned Provider, Service, Assets and work items | — | — | — |
| `citizen` | Own profile and selected Village preference. May use public Village discovery and self booking prechecks | — | — | Own profile only. Residence verification remains open |

Service assignment powers belong to Service Assignment and confer no geography write access. POC designation is a contact responsibility and grants no permissions.

## Operation and target checks

| Operation | Candidate permission | Required target check |
|---|---|---|
| List or read geography | `geography.read` | Resolve stored ancestry. Scope rows and counts before pagination. On nested routes verify the child belongs to the stated parent |
| Create geography | `geography.create` | Require explicit global `super_admin` grant. Child creation requires an existing active parent path |
| Reparent or deactivate geography | Open | Require approval of the lifecycle rules and audit workflow before exposure |
| Global Super Admin, State, District or Taluka admin creates the immediate child admin and grants scope atomically | `user.create.scope` on the explicit parent admin grant | State admin creation requires an explicit global Super Admin grant and an active State. Lower levels require an active path containing the caller's immediate parent anchor. Peer, higher, and skipped roles are forbidden. An out-of-scope child returns a concealed 404 |
| Assign or remove a POC | Open | Require approval of eligible actors, target scopes, and cardinality first |

Allow only when the caller is authenticated and active, the session is valid, and the authorization version is current. A single applicable grant must satisfy both permission and target scope. A permission in one grant cannot be paired with a scope from another. Also enforce applicable provider, service, ownership, resource-state, and separation-of-duty constraints. Use method-level checks and enforce domain invariants in the owning module.

Use a common authorization policy for list, detail, and nested endpoints. Return HTTP 401 for unauthenticated requests. Document 403 versus concealed 404 behavior per contract. Audit administrative changes with actor, action, target, outcome, timestamp, and correlation ID.

## Open decisions before implementation

Creation authority and Stage 2 read visibility are approved. Record decisions for remaining operations in the relevant ADR or API contract.

| ID | Decision | Proposed default for review | Owner |
|---|---|---|---|
| IG-01 | Who can create, edit, deactivate, or reparent geography? | Global `super_admin` creation implemented under [ADR-0011](../01-architecture/adr/ADR-0011-geography-creation.md). Edits and lifecycle mutations remain open | Product owner |
| IG-02 | First read visibility and resource concealment | Approved. Read active, in-scope Villages only and return concealed 404s. Ancestor details and inactive reads remain outside the contract | Confirmed by requester |
| IG-03 | Administrator delegation and grant limits | Global-to-State, State-to-District, District-to-Taluka and Taluka-to-Village account-and-grant creation implemented. Village user management and broader grant rules stay open | Product and technical owners |
| IG-04 | Bootstrap and access-token controls | Bootstrap, temporary password change, five-minute JWT issuance and current-session checks implemented. Production key ownership, rotation, MFA and recovery operations remain open | Technical owner |
| IG-05 | How is citizen residence established, and what can citizens and providers discover? | Public discovery and booking prechecks use the separate Citizen endpoints. Residence verification remains open under [ADR-0021](../01-architecture/adr/ADR-0021-citizen-access-and-publication.md) | Product owner |
| IG-06 | At which levels are POCs required, how many are allowed, who assigns them, and can a POC also hold an admin or operator role? | Defer POC changes. Apply any separately granted role independently | Product owner |

## Acceptance cases

| Case | Expected outcome |
|---|---|
| State admin with a read grant requests a descendant Village | Allowed |
| Admin at any of the four levels requests a peer branch | Denied or concealed according to the contract |
| Village admin has grants for Villages A and B and requests a paginated list | Only A and B appear, with counts scoped to permitted rows |
| Caller supplies a child ID under the wrong nested parent | No child data returned |
| Permission and target scope come from different grants | Denied |
| Caller is anonymous, inactive, revoked, or has a stale authorization version | Access denied under the authentication/session policy |
| Admin targets a peer role, higher role, or out-of-branch scope | Denied without creating an account or grant |
| Caller only has a POC assignment or a Provider/Service role | Administrative geography read denied |

Review the [bootstrap proposal](../01-architecture/adr/ADR-0008-first-admin-bootstrap.md), [ERD](identity-geography-erd.md), [JWT flow](../03-api/authentication.md), and [Village read contract](../03-api/geography-read-village.md) before implementation.
