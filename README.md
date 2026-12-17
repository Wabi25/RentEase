# RentEase

RentEase is a modular Android rental-management app. It supports one active
backend per session: local seeded DEMO, Google Apps Script with Sheets/Drive, or
Supabase Auth/Postgres/Storage. Backend selection never dual-writes or migrates
data automatically.

## Modules

- `app`: application entry point, Navigation Compose and WorkManager setup
- `feature:auth`, `feature:property`: Google sign-in and property/unit flows
- `feature:tenant`: local tenant profiles and tenancy lifecycle
- `feature:billing`: local rent schedules, charge drafts, posting and corrections
- `feature:invoices`: invoice drafts, issuance and on-device PDF generation
- `core:database`: Room persistence and migrations
- `core:domain`: repository contracts and use cases
- `core:data`: Room-backed repositories and outbox creation
- `core:sync`: backend selection, Apps Script/Supabase clients, Google ID-token
  retrieval and WorkManager
- `backend/apps-script`: Apps Script API, Registry mapping, token verification,
  default-deny role gate and Node-based seeded development harness

The default provider is DEMO. Debug builds display a provider badge; tap the
app version seven times to open Developer settings. Changing providers signs
the current account out. Room cache databases are scoped by backend and account.
Sheets and Supabase requests use backend authorization; DEMO is local seeded
data and needs no cloud configuration. See `docs/DECISIONS.md` for current
behavior and known deferrals. In particular, tenant invoice access and static
payment QR display are not yet connected to the tenant portal.

## Build and tests

Use JDK 17 or newer and an Android SDK with API 36 installed. Copy
`local.properties.example` to the root `local.properties` (preserving any
existing `sdk.dir`). DEMO works without cloud config. For real backends, enter
the relevant public configuration:

```properties
googleWebClientId=YOUR_WEB_OAUTH_CLIENT_ID
appsScriptApiUrl=https://script.google.com/macros/s/YOUR_DEPLOYMENT_ID/exec
supabaseUrl=https://YOUR_PROJECT_ID.supabase.co
supabaseAnonKey=YOUR_SUPABASE_ANON_KEY
backendProvider=DEMO
privacyNoticeVersion=1
```

The app also reads these Gradle properties from
`%USERPROFILE%\.gradle\gradle.properties`. Actual `local.properties` files are
ignored by Git. See [`backend/apps-script/DEPLOY.md`](backend/apps-script/DEPLOY.md)
for Apps Script deployment, and `docs/LIVE_BACKEND_SETUP.md` for backend and
OAuth setup. Never put a Supabase service-role key in the app.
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
when a device or emulator is available. The debug APK is written to
`app\build\outputs\apk\debug\app-debug.apk`. The CI workflow uploads this APK as
the `rentease-stage5-debug-apk` artifact.

## Apps Script deployment

Follow [`backend/apps-script/DEPLOY.md`](backend/apps-script/DEPLOY.md) for
standalone project creation, clasp/manual upload, all Script Properties,
Registry initialization via `setupRegistry()`, authorization scopes, Web App
deployment, Android local configuration, and end-to-end sign-in verification.
Deploy as **Execute as: me** and **Who has access: Anyone**; requests are
verified and role-gated by the API. No Firebase configuration, OAuth secrets,
or production signing credentials belong in the repository.

The Apps Script service retains its existing access and invoice endpoints and
includes tenant proof/payment endpoints. Supabase changes and authorization are
defined in `supabase/migrations`; inspect and test locally before applying to a
hosted project. The Android app's debug build can be tested locally with DEMO
before configuring either service. See `docs/TESTING_GUIDE.md` for the
walkthrough and verification boundaries.

The Android consent screen includes a short disclosure summary. Review and
replace that copy with the approved privacy notice before production release,
and increment the client and server notice versions together when its contents
change.

Room schema export is enabled and destructive migration fallback is not
configured. Financial amounts remain integer ISO minor units; posted charges
remain immutable and are corrected with reversals or signed adjustments.
