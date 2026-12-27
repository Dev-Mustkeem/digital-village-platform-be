# Stage 7 Citizen Appointment Booking Handover

The Postman URLs below assume `{{baseUrl}}` ends with `/api/v1/`.

## Browse without signing in

These GETs take no request body. The search matches a Village name, code or District name. List pagination defaults to `limit=20` and `offset=0`, with a maximum limit of 100.

```text
GET {{baseUrl}}public/villages?q=Satnavari
GET {{baseUrl}}public/villages/{{villageId}}/services
```

Copy the Village `id` into `villageId`. The service list includes a public name, summary, `bookingReady`, and a selectable `assignmentId`. Use that identifier as `villageAssignmentId`. Only published offerings with an active provider, approved revision, active geography and active assignment ancestry are visible. A valid Village with no visible services returns an empty page.

## Publish a Village service as super admin

Use the global super admin bearer token and `Content-Type: application/json`. Use the `id` from Village service assignment as `villageAssignmentId`.

```text
PUT {{baseUrl}}providers/{{providerId}}/services/{{serviceId}}/village-assignments/{{villageAssignmentId}}/citizen-settings
```

```json
{
  "publicName": "Water support",
  "publicSummary": "Book a water support consultation",
  "published": true,
  "bookingEnabled": true
}
```

Use public-facing copy only. Omit the summary to clear it. Set both flags to `false` to unpublish. A published service can be listed with `bookingEnabled: false`. Booking readiness also requires an active registered asset for that service in the Village. Existing assignments start unpublished. The first publication and subsequent changes append audit events. Repeating the identical PUT adds no event.

## Register and sign in

Registration takes a full name, unique email, unique phone number, a password of 6–128 characters, and an active Village identifier. The password must contain at least two distinct characters. Registration returns the newly created profile. Email is trimmed and lowercased. Use an international phone number with a leading `+`, or an Indian mobile number of ten digits that will be stored with the `+91` prefix. Both identifiers are self-declared. Use a unique password stored privately in your Postman environment.

```text
POST {{baseUrl}}citizens/register
```

```json
{
  "phoneNumber": "9876543210",
  "fullName": "Asha Patil",
  "email": "citizen@example.test",
  "password": "{{citizenPassword}}",
  "villageId": "{{villageId}}"
}
```

```text
POST {{baseUrl}}citizens/login
```

```json
{
  "email": "citizen@example.test",
  "password": "{{citizenPassword}}"
}
```

For phone login, send the same password with `phoneNumber`. Send exactly one login identifier.

```json
{
  "phoneNumber": "+919876543210",
  "password": "{{citizenPassword}}"
}
```

Save the returned `accessToken` and `refreshToken` in private environment variables. The access token lasts five minutes. Refresh and logout use the existing session routes, each with body `{"refreshToken":"{{citizenRefreshToken}}"}`.

```text
POST {{baseUrl}}auth/refresh
POST {{baseUrl}}auth/logout
```

### Upgrade a username-only citizen once

```text
POST {{baseUrl}}citizens/complete-registration
```

```json
{
  "username": "village-resident",
  "password": "{{citizenPassword}}",
  "phoneNumber": "9876543210",
  "fullName": "Asha Patil",
  "email": "citizen@example.test"
}
```

This returns the upgraded profile with the existing `citizenId` and selected Village. The password stays valid. Sign in with email or phone afterward. Legacy profiles retrieved through an existing session show null contact details and full name until upgraded.

## Read your profile or change Village

Use the citizen's bearer token. The GET takes no request body.

```text
GET {{baseUrl}}citizens/me
PUT {{baseUrl}}citizens/me/village
```

```json
{
  "villageId": "{{villageId}}"
}
```

## Check booking eligibility

Use the citizen's bearer token. This GET takes no request body.

```text
GET {{baseUrl}}citizens/me/villages/{{villageId}}/services/{{villageAssignmentId}}/booking-eligibility
```

`200 OK` returns `eligible` and a reason. `VILLAGE_MISMATCH` means the service's Village differs from your profile preference. `BOOKING_DISABLED` means the publisher disabled booking. `ACTIVE_ASSET_REQUIRED` means the enabled service lacks an active registered asset in that Village. An unpublished, inactive or mismatched assignment UUID returns a concealed `404`.

## Create appointment availability as the provider owner

Use the active provider owner's bearer token. The assignment must belong to the provider and service, its complete assignment chain must be active, and its pinned service revision must remain approved. Timestamps must be UTC, start in the future, end after the start, and define no more than 24 hours. Repeating the same interval returns `409 APPOINTMENT_SLOT_CONFLICT`.

```text
POST {{baseUrl}}providers/{{providerId}}/services/{{serviceId}}/village-assignments/{{villageAssignmentId}}/appointment-slots
```

```json
{
  "startsAt": "2027-01-15T09:00:00Z",
  "endsAt": "2027-01-15T09:30:00Z"
}
```

Save the `id` from the `201 Created` response as `appointmentSlotId`.

## List slots and book as an eligible citizen

Use the citizen bearer token. The list has no request body and supports `limit` and `offset`. Eligibility is rechecked before listing and booking. Booked and elapsed slots are never returned.

```text
GET {{baseUrl}}citizens/me/villages/{{villageId}}/services/{{villageAssignmentId}}/appointment-slots?limit=20&offset=0
```

```text
POST {{baseUrl}}citizens/me/villages/{{villageId}}/services/{{villageAssignmentId}}/appointments
```

```json
{
  "slotId": "{{appointmentSlotId}}"
}
```

The booking response is `201 Created` with the appointment `id`, slot, Village assignment, Village, UTC interval, and `BOOKED` status. The slot is locked during the transaction and `appointment_booking.slot_id` is unique, so only one request can claim it. A later or concurrent claim returns `409 APPOINTMENT_SLOT_ALREADY_BOOKED`. A missing, elapsed, or route-mismatched slot returns concealed `404 APPOINTMENT_SLOT_NOT_FOUND`. If the citizen's selected Village or live service policy changes, listing and booking return `409 APPOINTMENT_BOOKING_NOT_ELIGIBLE`.

V22 adds citizen identity grants, profile preferences, publication settings and events, and a public read projection. V23 adds private citizen contact aliases and the profile full name. V24 adds provider-owned appointment slots, exclusive citizen bookings, chronological availability indexes, and the `appointment.slot.create` service-owner permission. Registration admits ten attempts per direct network source in five minutes. Login and legacy upgrade share the existing source and account limits. Configure trusted client address handling and public edge limits before an internet-facing rollout. See [OpenAPI](../03-api/openapi.yaml) and [ADR-0021](../01-architecture/adr/ADR-0021-citizen-access-and-publication.md).

Remote PostgreSQL verification status is recorded after the Stage 7 verification run. Integration coverage includes provider-scoped slot creation, duplicate availability rejection, eligible citizen discovery, exclusive booking, removal of booked slots from availability, and double-booking conflict behavior. Test records roll back.
