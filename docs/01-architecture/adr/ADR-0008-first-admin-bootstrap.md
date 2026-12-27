# ADR-0008 First Administrator Bootstrap

- Status: Accepted and implemented for the deployment operator
- Decision owner: Technical owner, with the deployment and security owners
- Related requirements: FR-008

## Context

A fresh deployment needs one named administrator with global scope. The first account must be provisioned before the authenticated administration API can be used.

## Decision

Use an explicit, one-off deployment command with HTTP disabled. An authorized operator runs it against the intended environment after migrations, using a dedicated database identity with the minimum privileges required for bootstrap. Standard application startup does not run this command.

1. The technical owner approves the named account and target environment. The operator verifies the approved environment and supplies the account identifier and an initial password through masked input or a protected secret input stream. Command arguments, startup properties and logs must contain no password.
2. In one transaction, claim the unique bootstrap marker, confirm no global `super_admin` grant already exists, persist the named account with an Argon2id password hash, add its explicit global grant, and persist a security audit event. Unique database constraints make concurrent attempts safe. A failed transaction leaves the environment eligible for retry.
3. A successful bootstrap marks the account as requiring a password change and issues no session. Over TLS, the named administrator uses the initial password to complete a credential-change flow. Only then may normal login issue tokens. The initial password is delivered over an approved secret-sharing channel and removed from the bootstrap input source afterward.
4. Subsequent invocations fail closed, even if the initial account is disabled or removed. Remove the operator's bootstrap access after verification. Establish a separate, audited recovery procedure for a lost global administrator before production.

Record the target account ID, operator identity from the deployment audit trail, environment, outcome, timestamp and correlation ID. Keep bootstrap and authentication decisions auditable even before the business Audit module is implemented. The [ERD](../../02-domain/identity-geography-erd.md) proposes an identity-owned security record for this slice.

## Alternatives considered

- Default seeded administrator credentials create a shared privileged account and risk password reuse across environments.
- An unauthenticated setup endpoint exposes a privileged operation on the normal application network.

## Consequences and rollout

Bootstrap requires an authorized deployment operator and a secure initial-password delivery channel. Test a clean bootstrap, a concurrent bootstrap attempt, a failed-transaction retry, and a second attempt after successful bootstrap. Verify audit evidence and that normal login requires credential change before token issuance.

See the [operator and login handover](../../07-handover/administrator-activation.md) for command arguments, credential handling, and checks. Privileged-account MFA and a global account recovery procedure remain production rollout prerequisites.
