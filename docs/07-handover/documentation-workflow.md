# Documentation Workflow for Handover

Architecture changes, decisions, and API changes ship with their documentation in the same change. Use the [templates](../templates/) and [stage gates](../00-product/documentation-stage-gates.md) to check what the receiving developer needs.

| Change | Documentation to update |
|---|---|
| Architecture or security decision | Add or update an ADR under `docs/01-architecture/adr/` with status, owner, date, alternatives, consequences, and rollout. Link it from the architecture overview or affected module |
| API implementation or behavior change | Update the API contract and OpenAPI under `docs/03-api/`. Include method and path, authentication, permission and scope, validation, examples, errors, compatibility, and linked tests |
| Persistence or operational change | Update the ERD, data dictionary, migration guide, or runbook as applicable. Record migration order, verification, and forward-fix or recovery steps |

Before handover, record the last verified startup and test commands, system status, known issues, deferred work, and decision owners. Link the ADRs, APIs and migrations so the next developer can trace each change from intent to verification. Document how to obtain environment access through the approved channel and keep credentials out of handover material.
