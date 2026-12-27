# API Service Catalog

## Create draft

`POST /api/v1/providers/{providerId}/services` requires a bearer token for the active provider's `service_owner` and `Content-Type: application/json`.

```json
{
  "code": "RURAL-SUPPORT",
  "name": "Rural Support",
  "description": "Assistance with local service requests."
}
```

`code` and `name` are required. The code is trimmed, uppercased, and unique within the provider. It must start with an ASCII letter or digit and can contain up to 32 letters, digits, hyphens, or underscores. The name is trimmed and limited to 160 characters. `description` is optional and limited to 2,000 characters when present.

`201 Created` returns the service UUID and its first revision in `DRAFT`.

## Submit draft

`POST /api/v1/providers/{providerId}/services/{serviceId}/submit` requires the active provider owner's bearer token. **Request body: none.** The operation transitions only the provider's own `DRAFT` to `SUBMITTED`.

## Approve submission

`POST /api/v1/providers/{providerId}/services/{serviceId}/approve` requires a global `super_admin` bearer token. **Request body: none.** The operation transitions a `SUBMITTED` revision to `APPROVED` while the provider is active.

Both transitions return `200 OK` with the updated projection. Responses include `id` (service UUID), `providerId`, `code`, `revisionId`, `revisionNumber`, `name`, optional `description`, and `status`. The server correlates and audits draft creation, submission and approval with actor, revision, resulting status and timestamp.

| HTTP | Code | Condition |
|---|---|---|
| 400 | `INVALID_SERVICE_INPUT` or `INVALID_PATH_PARAMETER` | Invalid draft fields or malformed path UUID |
| 401 | `AUTHENTICATION_REQUIRED` | Missing or invalid bearer credentials |
| 403 | `ACCESS_DENIED` | Approval requires an explicit global grant |
| 404 | `PROVIDER_NOT_FOUND` | Provider missing, inactive or outside the caller's create or submit scope |
| 404 | `SERVICE_NOT_FOUND` | Service missing or belongs to a different provider than the path |
| 409 | `SERVICE_CODE_CONFLICT` or `SERVICE_STATE_CONFLICT` | Duplicate provider-local code or invalid transition |
| 415 | `UNSUPPORTED_MEDIA_TYPE` | Draft creation body is not JSON |
