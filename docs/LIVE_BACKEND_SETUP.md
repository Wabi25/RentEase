# Stage 5 live backend setup

No values need to be sent in chat. Do not enable billing, add a payment method, or place a service-role key in the app.

## Local app configuration

Copy `local.properties.example` to the repository root as `local.properties`, preserving any existing `sdk.dir`. Set:

```properties
googleWebClientId=YOUR_WEB_OAUTH_CLIENT_ID
appsScriptApiUrl=https://script.google.com/macros/s/YOUR_DEPLOYMENT_ID/exec
supabaseUrl=https://YOUR_PROJECT_ID.supabase.co
supabaseAnonKey=YOUR_SUPABASE_ANON_KEY
backendProvider=DEMO
privacyNoticeVersion=1
```

Use the Apps Script URL for SHEETS or the project URL and public anon/publishable key for SUPABASE. Leave `backendProvider=DEMO` for a no-network default; the provider can be changed in the debug Developer settings screen. `local.properties` is ignored by Git. Never add a Supabase `service_role`/secret key, database password, OAuth client secret, or Firebase Admin credential.

## Google OAuth

1. In Google Cloud Console, create a Web OAuth client. For Supabase, register `https://<project-ref>.supabase.co/auth/v1/callback` as its authorized redirect URI and configure the Google provider under Supabase Authentication.
2. Create an Android OAuth client for application ID `com.wabi25.rentease` and the debug signing certificate SHA-1. Get the local debug certificate with `keytool -list -v -keystore "$env:USERPROFILE\.android\debug.keystore" -alias androiddebugkey -storepass android -keypass android`.
3. Set the Web client ID in `googleWebClientId`. Configure the Google provider with the provider-specific Web/Android client IDs as required by the Supabase or Apps Script setup.
4. SHEETS deployment and authorization steps are documented in [`backend/apps-script/DEPLOY.md`](../backend/apps-script/DEPLOY.md). Deploy the Apps Script Web App with the required execution identity and API role checks; do not make a service credential available to the Android app.

The debug APK is signed with a local debug key; each tester's OAuth setup must match the certificate used for that APK. Real Google sign-in was not verified as part of the local build.

## Supabase project setup (Free plan)

1. Create a Supabase Free project without enabling billing or adding a card. Stop if the console requires payment setup.
2. In Authentication, enable Google using the OAuth Web client and callback above. Add the authorized redirect URL(s) required by the project and app.
3. Install Docker Desktop and the Supabase CLI locally. From the repository root, inspect the SQL migrations, then apply them to a local stack first:

   ```powershell
   .\scripts\test-local-supabase.ps1
   ```

4. Only after reviewing local results, explicitly apply the migration to the intended Free project using the Supabase CLI. Do not use a production dataset for initial testing.
5. Put only the project URL and public anon/publishable key in `local.properties`. Build/install the debug APK, tap the app version seven times, choose **SUPABASE**, and sign in with the configured Google account.

The local script resets/stops its local Supabase stack during test cleanup. It does not configure or migrate any hosted project. The Android app must never contain a service-role key.

## Verification boundary

No hosted Apps Script deployment, Supabase project, live Google sign-in, storage upload, physical device, or billing configuration is verified by these instructions. No payment confirmation is automated; static payment details and a reference are not proof of settlement.
