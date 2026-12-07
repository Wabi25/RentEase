# RentEase

RentEase is a modular Android rental-management app. Room is the offline source
of truth. The backend is a Google Apps Script Web App that owns all access to
Google Sheets and Drive; the Android app never calls either service directly.

## Modules

- `app`: application entry point, Navigation Compose and WorkManager setup
- `feature:auth`, `feature:property`: Google sign-in and property/unit flows
- `feature:tenant`: local tenant profiles and tenancy lifecycle
- `feature:billing`: local rent schedules, charge drafts, posting and corrections
- `feature:invoices`: invoice drafts, issuance and on-device PDF generation
- `core:database`: Room persistence and migrations
- `core:domain`: repository contracts and use cases
- `core:data`: Room-backed repositories and outbox creation
- `core:sync`: HTTPS Apps Script client, Google ID-token retrieval and WorkManager
- `backend/apps-script`: Apps Script API, Registry mapping, token verification,
  default-deny role gate and Node-based seeded development harness

Property, membership and invitation management use the Apps Script API. Android
keeps property, unit, tenant, tenancy and billing changes in Room and
synchronizes supported records through the WorkManager outbox. Tenant/billing
writes are limited to owners and admins; viewers can read the property
snapshot. The generic `syncOutbox` route is intentionally unavailable. The app
requires acceptance of the current privacy notice before normal API use.
Consent alone does not grant property access; an owner can accept consent and
then create the first property. Tenant acceptance remains recorded atomically
with the tenant's `requestAccess` request; tenant access and proof endpoints
remain out of scope.

## Build and tests

Use JDK 17 or newer and an Android SDK with API 36 installed. Copy
`local.properties.example` to the root `local.properties` (preserving any
existing `sdk.dir`) and configure the public Google Web OAuth client ID and
deployed Apps Script Web App URL:

```properties
googleWebClientId=YOUR_WEB_OAUTH_CLIENT_ID
appsScriptApiUrl=https://script.google.com/macros/s/YOUR_DEPLOYMENT_ID/exec
privacyNoticeVersion=1
```

The app also reads these Gradle properties from
`%USERPROFILE%\.gradle\gradle.properties`. Actual `local.properties` files are
ignored by Git. See [`backend/apps-script/DEPLOY.md`](backend/apps-script/DEPLOY.md)
for the complete Apps Script deployment and sign-in setup.
Set `ANDROID_HOME` to the SDK location if needed:

```powershell
$env:ANDROID_HOME = "$env:LOCALAPPDATA\Android\Sdk"
.\gradlew.bat assembleDebug
.\gradlew.bat testDebugUnitTest
.\gradlew.bat :core:database:compileDebugAndroidTestKotlin
```

The Apps Script logic has a seeded, dependency-free Node harness:

```powershell
Set-Location .\backend\apps-script
npm test
```

Run Android instrumentation tests with `.\gradlew.bat connectedDebugAndroidTest`
when a device or emulator is available. The Android app can be built without
backend configuration, but Google sign-in and API requests require the two
Gradle properties above.

## Apps Script deployment

Follow [`backend/apps-script/DEPLOY.md`](backend/apps-script/DEPLOY.md) for
standalone project creation, clasp/manual upload, all Script Properties,
Registry initialization via `setupRegistry()`, authorization scopes, Web App
deployment, Android local configuration, and end-to-end sign-in verification.
Deploy as **Execute as: me** and **Who has access: Anyone**; requests are
verified and role-gated by the API. No Firebase configuration, OAuth secrets,
or production signing credentials belong in the repository.

The API exposes public health, versioned consent acceptance, tenant
`requestAccess`, property create/list/update/archive/restore, member listing and
role/removal operations, invitation create/list/revoke/accept operations,
tenant-billing sync, and invoice settings/assets/draft/issue/void endpoints.
Owners/admins can write; viewers can read; tenant invoice access is denied.
property spreadsheets migrate sequentially to schema v4; existing columns are
preserved and new columns are appended only when the legacy header is a valid
prefix of the target schema.
The tenant consent record and access request are written under the same Apps
Script lock. Property and member writes are idempotent and role-gated; invitation
codes are email-bound, single-use, expire after seven days, and are stored only
as hashes. `uploadProof` and `listMyProofs` remain unavailable until a later
stage. Tenant access requests remain pending until a property manager approves
them; tenant-access approval and proof features are not part of this stage.

The Android consent screen includes a short disclosure summary. Review and
replace that copy with the approved privacy notice before production release,
and increment the client and server notice versions together when its contents
change.

Room schema export is enabled and destructive migration fallback is not
configured. Financial amounts remain integer ISO minor units; posted charges
remain immutable and are corrected with reversals or signed adjustments.
