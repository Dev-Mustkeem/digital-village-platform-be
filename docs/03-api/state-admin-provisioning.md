# API Provision State Administrator

`POST /api/v1/states/{stateId}/admins` requires a bearer token for a `super_admin` with an explicit global grant carrying `user.create.scope`. Use `Content-Type: application/json`.

```json
{
  "email": "new.state.admin@example.com",
  "role": "state_admin"
}
```

The path identifies an existing active State. Both JSON fields are required. The server trims and lowercases the email and accepts only the `state_admin` role on this endpoint. A successful request commits the named account, exact State grant, and `STATE_ADMIN_DELEGATED` audit event in one transaction.

HTTP `201 Created` returns `accountId`, `email`, `role`, `stateId`, `passwordChangeRequired`, and `temporaryPassword`. The response is marked `Cache-Control: no-store`. Deliver the temporary password through an approved secret-sharing channel. The new administrator must change it before login.

| HTTP | Code | Condition |
|---|---|---|
| 400 | `INVALID_ADMIN_PROVISIONING_INPUT` | Invalid State UUID or email, or missing role |
| 401 | `AUTHENTICATION_REQUIRED` | Missing or invalid bearer token |
| 403 | `ACCESS_DENIED` | Missing explicit global super admin grant or wrong target role |
| 404 | `STATE_NOT_FOUND` | Missing or inactive State |
| 409 | `ADMIN_ACCOUNT_CONFLICT` | An account already uses the email. The original credential remains undisclosed |
| 415 | `UNSUPPORTED_MEDIA_TYPE` | Missing or unsupported request Content-Type |

The audit event includes acting account, new account, State anchor, correlation ID, outcome, and timestamp. It contains no password.
