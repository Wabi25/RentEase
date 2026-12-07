# RentEase Apps Script deployment

The backend is a **standalone Apps Script project**, not a script bound to the
Registry spreadsheet. It runs as the deploying Google account and opens the
Registry and property files by ID. Keep those files owned by that account and
do not share them directly with app users.

## 1. Create the Registry spreadsheet

1. Sign in to the Google account that will own the backend and its data.
2. Create a blank Google spreadsheet named `RentEase Registry`.
3. Copy the spreadsheet ID from its URL:
   `https://docs.google.com/spreadsheets/d/SPREADSHEET_ID/edit`.
4. Do not create tabs or edit headers manually; `setupRegistry()` creates and
   validates the `Properties`, `Users`, and `ClientRequests` tabs.

## 2. Create the standalone Apps Script project

Create a standalone project from Google Drive (`New` → `More` → `Google Apps
Script`) or from [script.google.com](https://script.google.com). Do not open
Apps Script from the spreadsheet's `Extensions` menu; that would create a
bound project.

There are two ways to upload the source.

### Option A: clasp

Install clasp and sign in:

```powershell
npm install --global @google/clasp
clasp login
```

In `backend/apps-script`, copy `.clasp.example.json` to `.clasp.json`, replace
`SET_APPS_SCRIPT_ID_LOCALLY` with the standalone project's Script ID, and keep
`"rootDir": "src"`. `.clasp.json` is ignored by Git. Then upload without
force-overwriting remote files:

```powershell
Copy-Item .clasp.example.json .clasp.json
# Edit .clasp.json and set its scriptId before continuing.
clasp push
```

If clasp asks whether to overwrite mismatched files, stop and inspect the
project/source mapping rather than accepting an overwrite blindly.

### Option B: paste files in the Apps Script editor

In the editor, enable **Show `appsscript.json` manifest file in editor
(`Project Settings`)**. Create or replace each project file using the exact
filename and paste its matching source in this order:

1. `src/appsscript.json` → the Apps Script manifest file `appsscript.json`
2. `src/Schema.gs` → `Schema.gs`
3. `src/Registry.gs` → `Registry.gs`
4. `src/Auth.gs` → `Auth.gs`
5. `src/Idempotency.gs` → `Idempotency.gs`
6. `src/Management.gs` → `Management.gs`
7. `src/TenantBilling.gs` → `TenantBilling.gs`
8. `src/AccessRequests.gs` → `AccessRequests.gs`
9. `src/Notifications.gs` → `Notifications.gs`
10. `src/Invoices.gs` → `Invoices.gs`
11. `src/Payments.gs` → `Payments.gs`
12. `src/Api.gs` → `Api.gs`

## 3. Set Script Properties

In Apps Script, open **Project Settings** → **Script Properties** and set the
three required properties. `NOTIFICATION_EMAIL_FALLBACK` is optional:

| Name | Value |
| --- | --- |
| `REGISTRY_SPREADSHEET_ID` | Only the actual spreadsheet ID segment from its URL; do not enter the full URL or this description. |
| `GOOGLE_OAUTH_CLIENT_ID` | The Google Cloud **Web application OAuth client ID** used by the Android app to request Google ID tokens. This is a public client ID, not its client secret. |
| `PRIVACY_NOTICE_VERSION` | The current notice version as a string, initially `1`; keep it equal to Android's `privacyNoticeVersion`. |
| `NOTIFICATION_EMAIL_FALLBACK` | Optional. Set to `true` to enable MailApp fallback notifications; leave unset or set to `false` for in-app notifications only. Daily mail quota is checked before each message. |

For example, for
`https://docs.google.com/spreadsheets/d/1AbC...XyZ/edit`, the property value is
the text between `/d/` and `/edit` (`1AbC...XyZ`), not the URL. Use the ID from
the spreadsheet you actually created; the abbreviated value here is illustrative.

Never put an OAuth client secret, service-account key, access token, refresh
token, or Registry ID in source control. The Web client ID and `/exec` URL are
not passwords, but keep the environment-specific values in local configuration
rather than source files.

## 4. Initialize and authorize the Registry

In the Apps Script editor, select `setupRegistry` and choose **Run**. Review
and approve the requested Google authorization. The function reads
`REGISTRY_SPREADSHEET_ID`, creates the three Registry tabs with the expected
headers, and refuses mismatched existing headers. Confirm the tabs were
created before deploying.

Then select `setupBillingMaintenanceTrigger` and choose **Run** once to install
the daily late-fee assessment trigger. It is idempotent and avoids duplicate
triggers.

If `setupRegistry()` reports `Illegal spreadsheet id or key`, check that
`REGISTRY_SPREADSHEET_ID` contains only the actual ID segment above. Correct
the Script Property and run `setupRegistry()` again; a new Web App deployment
is not needed for a Script Property change.

The manifest at `src/appsscript.json` requests these scopes:

- `https://www.googleapis.com/auth/spreadsheets`
- `https://www.googleapis.com/auth/drive`
- `https://www.googleapis.com/auth/script.external_request`
- `https://www.googleapis.com/auth/script.send_mail`
- `https://www.googleapis.com/auth/script.scriptapp`

`script.scriptapp` is the Stage 5 addition; the other four scopes were already
required by the earlier backend. After replacing the manifest or source, run
`setupRegistry()` in the editor and approve the renewed authorization request.
Also run `setupBillingMaintenanceTrigger()` once if the daily trigger has not
already been installed. Drive access is used for private property
folders/assets, external requests verify Google ID tokens, mail access sends
invitations and optional fallback notifications, and the new script-app scope
installs the daily maintenance trigger.

## 5. Deploy the Web App

1. Choose **Deploy** → **New deployment** → **Web app**.
2. Set **Execute as** to **Me**.
3. Set **Who has access** to **Anyone**.
4. Deploy and complete any authorization prompt.
5. Copy the deployed URL ending in `/exec`; do not use the editor's `/dev`
   test URL in Android.

If the Google Workspace administrator does not permit **Anyone** access, the
Web App cannot be deployed with the required public endpoint from that account;
use an account/environment whose policy permits this setting.

After updating the script, re-authorize it as described above, then create a
**new deployment version**: choose **Deploy** → **Manage deployments**, edit
the Web App deployment, select **New version**, and deploy. Do not rely on the
old deployed version. Copy the resulting `/exec` URL into Android's
`local.properties` as described below. The local harness does not deploy or
verify a live Apps Script project.

## 6. Configure the Android app

Copy or merge `local.properties.example` into the repository-root
`local.properties`, preserving any existing `sdk.dir`. Set:

```properties
googleWebClientId=YOUR_WEB_OAUTH_CLIENT_ID
appsScriptApiUrl=https://script.google.com/macros/s/YOUR_DEPLOYMENT_ID/exec
privacyNoticeVersion=1
```

`app/build.gradle.kts` reads these values from `local.properties`, falling back
to Gradle properties when supplied. It exposes them as app resources; no
secrets are required. The root `.gitignore` excludes `local.properties`.
Alternatively, put the same Gradle properties in
`%USERPROFILE%\.gradle\gradle.properties`.

In Google Cloud Console, configure the OAuth consent screen and OAuth clients
for the app. Use a Web application client ID as `googleWebClientId` and
`GOOGLE_OAUTH_CLIENT_ID`; configure the Android client with package
`com.wabi25.rentease` and the signing certificate SHA-1 for the build being
tested. Use test users while the consent screen is in testing mode.

## 7. End-to-end smoke test

1. Confirm the Registry tabs exist and the Web App `/exec` deployment is
   current.
2. Set matching Web OAuth client IDs in Script Properties and
   `local.properties`; set matching privacy notice versions.
3. Build and install the app:

   ```powershell
   .\gradlew.bat :app:assembleDebug
   ```

4. Sign in with an allowed Google test account and accept the current privacy
   notice. The app should reach the property screen through the deployed API.
5. Create a property and verify that the API provisions its spreadsheet and
   private Drive folder, records the mapping in the Registry, and allows the
   owner to reload the property list.

Do not manually share the Registry spreadsheet, a property spreadsheet, or a
property Drive folder with the signed-in test user. Android accesses them only
through the Apps Script API. Tenant access requests remain pending until an
owner/admin approves them; proof uploads and payment review require the
deployed Stage 5 code and a test property with an approved tenant.
