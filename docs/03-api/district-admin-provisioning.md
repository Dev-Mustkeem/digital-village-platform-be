# API Provision District Administrator

`POST /api/v1/districts/{districtId}/admins` accepts a State administrator's bearer token and `Content-Type: application/json`. The caller needs `user.create.scope` on an explicit State admin grant for the active State that contains the active target District.

## Request body

```json
{
  "email": "new.district.admin@example.com",
  "role": "district_admin"
}
```

Both fields are required. The server trims and lowercases the email. The only supported target role is `district_admin`. The District UUID comes from the path. The server derives the State from the stored hierarchy. A caller cannot use this operation to assign a peer or higher role or attach a role to an existing account.

## Success response

HTTP `201 Created` returns `accountId`, `email`, `role`, `districtId`, `passwordChangeRequired`, and a generated `temporaryPassword`. The response is marked `Cache-Control: no-store`. The password is shown in this response only. Deliver it to the named administrator through an approved secret-sharing channel. The named administrator uses that password with `POST /api/v1/auth/initial-password` and then signs in with the replacement.

| HTTP | Code | Condition |
|---|---|---|
| 400 | `INVALID_ADMIN_PROVISIONING_INPUT` | Invalid District UUID, email or missing role |
| 401 | `AUTHENTICATION_REQUIRED` | Missing, invalid or revoked access token |
| 403 | `ACCESS_DENIED` | Caller lacks a delegated State grant, or requested a role other than `district_admin` |
| 404 | `DISTRICT_NOT_FOUND` | Missing District, inactive ancestry, or District outside the caller's eligible State grants |
| 409 | `ADMIN_ACCOUNT_CONFLICT` | Email already belongs to an account |
| 415 | `UNSUPPORTED_MEDIA_TYPE` | Request body is not JSON |

The account, one District grant, and `DISTRICT_ADMIN_DELEGATED` audit event commit together. The event records the acting account, target account, District scope, outcome, correlation ID, and timestamp. Credential material is excluded. Duplicate retries return a conflict and cannot retrieve or reset the temporary password.
