# API Provision Taluka and Village Administrators

Both operations require a current bearer token and `Content-Type: application/json`. The caller must hold `user.create.scope` through an explicit admin grant on the target's immediate parent. All nodes in the geography path must be active.

## District admin creates a Taluka admin

`POST /api/v1/talukas/{talukaId}/admins`

```json
{
  "email": "new.taluka.admin@example.com",
  "role": "taluka_admin"
}
```

Success returns `201 Created` with `accountId`, `email`, `role`, `talukaId`, `passwordChangeRequired`, and `temporaryPassword`.

## Taluka admin creates a Village admin

`POST /api/v1/villages/{villageId}/admins`

```json
{
  "email": "new.village.admin@example.com",
  "role": "village_admin"
}
```

Success returns `201 Created` with `accountId`, `email`, `role`, `villageId`, `passwordChangeRequired`, and `temporaryPassword`.

Both fields are required. The server trims and lowercases the email. The endpoint controls the permitted target role and the path determines scope. The server writes the account, grant, and `TALUKA_ADMIN_DELEGATED` or `VILLAGE_ADMIN_DELEGATED` audit event atomically. The event records the actor, created account, grant anchor, time, outcome, and correlation ID. The response has `Cache-Control: no-store`. Deliver the generated temporary password through an approved secret-sharing channel. The new administrator must change it before login.

| HTTP | Code | Condition |
|---|---|---|
| 400 | `INVALID_ADMIN_PROVISIONING_INPUT` | Invalid scope UUID or email, or a missing role field |
| 401 | `AUTHENTICATION_REQUIRED` | Missing, invalid or revoked bearer token |
| 403 | `ACCESS_DENIED` | No appropriate immediate parent grant or a forbidden requested role |
| 404 | `TALUKA_NOT_FOUND` or `VILLAGE_NOT_FOUND` | Missing, inactive, or outside the caller's eligible parent scope |
| 409 | `ADMIN_ACCOUNT_CONFLICT` | An account already uses the email. The previous credential is never returned |
| 415 | `UNSUPPORTED_MEDIA_TYPE` | Missing or unsupported request Content-Type |

See the [State-to-District contract](district-admin-provisioning.md) for the first step of the same delegation ladder and the [OpenAPI spec](openapi.yaml) for the full interface.
