# RentEase account and local setup

> Stage 5 Android configuration uses root `local.properties`, not `.env.local`. Follow [`LIVE_BACKEND_SETUP.md`](LIVE_BACKEND_SETUP.md) for the current app values and provider switching. The older toolchain notes below remain for local Supabase CLI setup only.

This repository is being built in stages. These steps prepare free-tier accounts and local credentials; they do not deploy anything. Do not add a payment method, enable billing, or upgrade a plan for this project. If a console requires billing, stop and report that blocker.

## 1. Create a Supabase project

1. Sign in at [Supabase](https://supabase.com/) and create an organization/project on the Free plan. Choose a strong database password and keep it in your password manager; it is not an app credential.
2. Select a region close to the intended users when available. Record the project reference from the project URL (`https://<project-ref>.supabase.co`).
3. In **Project Settings → API**, copy the project URL and the publishable key (or legacy `anon` key) into the matching fields in the root `.env.local`. These are public client values and must only be used with row-level security (RLS). Never copy the `service_role` or secret key into this repository, the Android app, CI, or chat.
4. Configure Google sign-in in **Authentication → Sign In / Providers → Google**. In Google Auth Platform, create a **Web application** OAuth client and register `https://<project-ref>.supabase.co/auth/v1/callback` as its authorized redirect URI. Enter that Web client ID and client secret in the Supabase Google provider. Create an **Android** OAuth client using the final application ID and the debug/release SHA-1 fingerprints printed by the setup script; add the Android client ID under Supabase provider **Client IDs**, with the Web client ID first when listing multiple IDs. Android Credential Manager should request a Google ID token for the Web client ID and pass the token to Supabase Auth. Add only the app's approved redirect/deep-link URLs under **Authentication → URL Configuration** after the Android redirect scheme is established.
5. Apply database migrations only after reviewing them and explicitly deciding to deploy. Local development commands are shown by `scripts/setup.ps1` or `scripts/setup.sh`; those scripts do not run cloud commands.

Keep project URL, project reference, and public anon/publishable key in ignored `.env.local`; never add real values to `.env.example`. Treat database passwords, OAuth client secrets, personal access tokens, and any Supabase secret/service-role key as secrets. A service-role key bypasses RLS and must never be shipped in the client.

## 2. Create Firebase for push only

1. Create a Firebase project without enabling billing. Do not add a card or enable Blaze. This project uses Firebase only for Firebase Cloud Messaging (FCM); auth, database, and file storage remain on Supabase.
2. Register an Android app using the final RentEase application ID. Download `google-services.json` into the Android app module when that module exists. It is ignored by Git; do not commit it or any Firebase Admin/service-account JSON.
3. Enable Cloud Messaging and follow the current Firebase console setup for Android. Store only non-secret Firebase client identifiers in local configuration. Do not place an Admin SDK credential in the Android app.
4. Device delivery, Firebase console state, and push delivery are not verified by local setup.

Firebase documents Cloud Messaging as a no-cost product; check the current [Firebase pricing page](https://firebase.google.com/pricing) and console terms before use. If a billing prompt appears, stop rather than accepting it.

## 3. Local tools and verification

On Windows 11, review and run the local tool installer and environment check:

```powershell
.\scripts\install-tools.ps1 -DryRun
.\scripts\install-tools.ps1
.\scripts\check-env.ps1
```

The installer uses the Android Studio bundled JBR and SDK, installs Firebase CLI globally and Supabase CLI as a project dev dependency, and prints each install command before running it. It skips already-installed tools. It does not configure cloud accounts, deploy resources, or collect secrets. If Android SDK Command-line Tools are missing, install them in Android Studio under **Tools → SDK Manager → SDK Tools → Android SDK Command-line Tools (latest)**, then rerun the installer. It installs platform tools, the platform/build tools matching `compileSdk`, and requests SDK license acceptance.

Docker Desktop requires CPU virtualization enabled in BIOS/UEFI. The installer reports the firmware setting and skips Docker installation while virtualization is disabled. After enabling virtualization, open an elevated PowerShell and run `.\scripts\install-tools.ps1 -EnableDockerPrereqs` to enable the WSL2 Windows features; this requires a Windows reboot, which the script will not initiate. A Gradle wrapper is included in the repository.

For other platforms, install Git, Node.js/npm 20+, Java JDK 17 or the version required by the Android Gradle Plugin, Android Studio/SDK, `keytool`, Supabase CLI, Firebase CLI, and GitHub CLI (`gh`) using official installation instructions.

Copy `.env.example` to `.env.local`, then fill in local project values. `.env.local`, `google-services.json`, signing keystores, and local Gradle configuration are ignored by Git. Run:

```powershell
.\scripts\setup.ps1 -DryRun
.\scripts\setup.ps1 -Verify
```

```sh
bash scripts/setup.sh --dry-run
bash scripts/setup.sh --verify
```

The setup scripts check local prerequisites and configuration, run a local secret-pattern scan, show debug/release SHA-1 fingerprints when the corresponding keystores exist, and print (but do not execute) suggested deployment/test commands. A missing release fingerprint is normal until a release keystore has been created. Never commit signing keys. `--dry-run` does not create or modify files and does not prompt.

`--verify` checks the local toolchain and required public client settings. It cannot verify console configuration, account ownership, billing status, RLS behavior on a live project, or device push delivery; those require manual review. Always verify that no billing plan/card was enabled.

## 4. GitHub Actions secrets (manual, optional)

Do not run secret-upload commands as part of local setup. If CI is later configured, authenticate `gh` to the intended repository and enter each approved secret through the CLI prompt/stdin, for example:

```sh
read -rs -p "Approved CI token: " token; printf '\n'
printf '%s' "$token" | gh secret set SUPABASE_ACCESS_TOKEN
unset token
```

Use the minimum required CI secrets. Never add a service-role key to CI for routine Android builds. Keep public client values in the repository's local environment or use repository variables if CI needs them. Review the workflow permissions before enabling scheduled jobs. No secrets are created by the setup scripts.

## 5. Local demo data and deployment boundary

Demo data must be generated locally and must not use a production project or real tenant information. Database migrations, Edge Function deployments, Storage changes, Google OAuth changes, and GitHub secret changes are all explicit operator actions; none are performed by this repository setup.
