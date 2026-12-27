# API Conventions

## Baseline

- Business APIs will use `/api/v1` after their contracts are approved.
- JSON is the default request and response format.
- JPA entities must never be serialized directly.
- Correlation uses `X-Correlation-ID`. Safe client values are propagated; missing or unsafe values are replaced with a UUID.
- Stack traces and internal exception details are never returned.

## Error envelope

```json
{
  "timestamp": "2026-12-26T12:00:00Z",
  "status": 400,
  "code": "VALIDATION_FAILED",
  "message": "Request validation failed",
  "path": "/api/v1/example",
  "correlationId": "b85f21cc-3fe1-4eb7-a035-632fe39125ba",
  "fieldErrors": [
    {
      "field": "name",
      "code": "NotBlank",
      "message": "must not be blank"
    }
  ]
}
```

Authentication failures use `401 AUTHENTICATION_REQUIRED`; authorization failures use `403 ACCESS_DENIED`. Feature-specific error codes must be documented with their API contract.

Once a request passes authentication, an unsupported method on a known route returns `405 METHOD_NOT_ALLOWED` with an `Allow` header.
