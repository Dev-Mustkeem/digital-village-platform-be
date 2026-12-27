# API Provider Management

## Onboard provider

`POST /api/v1/providers/onboarding` requires the bearer token of a global `super_admin` and `Content-Type: application/json`.

```json
{
  "legalName": "Example Rural Services Private Limited",
  "registrationAuthority": "IN-DEMO",
  "registrationNumber": "REG-2026-0042",
  "contactName": "Example Operations Contact",
  "contactEmail": "operations@example.com",
  "contactPhone": "+919876543210",
  "ownerEmail": "owner@example.com"
}
```

The example uses a synthetic issuing register and number. For real onboarding, supply the issuing register code and legal registration identifier that the admin will verify. All fields except `contactPhone` are required. The authority is a two-letter country prefix, a hyphen, and a register code of 1–29 uppercase letters, digits, or hyphens. The registration number has 1–64 letters, digits, dots, slashes or hyphens and starts with a letter or digit. Names are trimmed, with 1–160 characters for legal name and 1–120 for contact name. Emails are normalized and limited to 254 characters. The optional phone uses `+` followed by 8–15 digits, beginning with a nonzero country code digit.

`201 Created` returns the Provider UUID, submitted profile, and `PENDING_VERIFICATION`. The unique registration pair is normalized and protected by PostgreSQL. A duplicate returns `409 PROVIDER_REGISTRATION_CONFLICT`. Onboarding records `PROVIDER_ONBOARDED` without provisioning access.

## Activate provider

`POST /api/v1/providers/{providerId}/activate` requires a global `super_admin` bearer token. **Request body: none.** Confirm the registration and nominated owner before calling this administrative operation.

`200 OK` returns `providerId`, `status: ACTIVE`, `ownerAccountId`, `ownerEmail`, `passwordChangeRequired`, and a one-time `temporaryPassword`. Activation and the Identity owner grant commit together. Deliver the credential through the approved secret channel. Record `PROVIDER_ACTIVATED` with the verifier, owner ID, timestamp, and correlation ID. The nominated owner email must be new to Identity. A repeat activation returns `409 PROVIDER_STATE_CONFLICT`. An existing owner login returns `409 PROVIDER_OWNER_ACCOUNT_CONFLICT`.

## Read provider

`GET /api/v1/providers/{providerId}` requires a bearer token. **Request body: none.** A global administrator can read the profile at either stage. A provider owner can read their own active provider after first-password change and login. Missing providers, other providers, and inactive records for an owner return the same `404 PROVIDER_NOT_FOUND`.

The profile response contains `id`, `legalName`, `registrationAuthority`, `registrationNumber`, `contactName`, `contactEmail`, `contactPhone` when supplied, `ownerEmail`, and `status`. Responses disable caching. Invalid identifiers or onboarding fields return `400`; unauthorized writes return `403`; missing or invalid authentication returns `401`.
