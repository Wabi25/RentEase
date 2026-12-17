# RentEase Stage 5 testing guide

## Install the debug build

Build locally with JDK 17+ and Android SDK API 36:

```powershell
.\gradlew.bat assembleDebug
```

APK: `app\build\outputs\apk\debug\app-debug.apk`.

Install with USB debugging enabled and an authorized device:

```powershell
adb install -r app\build\outputs\apk\debug\app-debug.apk
```

Alternatively, transfer the APK to the phone and open it to install. Android may ask you to allow installation from that file app. The debug build is signed with Android's standard debug key.

## DEMO walkthrough (offline; do this first)

1. Launch RentEase. The debug provider badge should say `DEMO`.
2. Tap **Continue as demo owner**. Use the seeded property, unit, tenant, rent, charge, and payment screens. Open **Access & payments** to review the seeded tenant request and payment proof. Use the status, tenant-ID, and month filters; approve or decline items and inspect the payment and locally generated receipt PDF.
3. Sign out and choose **Continue as demo tenant**. Use the bottom navigation: **Home**, **Dues**, **Pay**, **History**, and **Account**. Select a due, enter amount/date/method/reference/note, attach JPEG/PNG/PDF proof, then submit. The outbox queues the request for retry; DEMO processes it locally.
4. Sign out and return as the demo owner to review the new proof. Try approve and decline paths, review notifications, void a posted payment with a required reason, and try the tenant's rejected-proof resubmission path.
5. To switch providers, tap the app version seven times to open Developer settings. Selecting another backend signs the current account out. Switching does not clear or copy other backend data. No late fee is assessed automatically.

DEMO is a usability walkthrough, not evidence that cloud authorization, Google sign-in, or storage access works.

## SHEETS and SUPABASE smoke checks

Configure a backend using `docs/LIVE_BACKEND_SETUP.md`, then select it from Developer settings. Use two Google accounts: one property owner/manager and one tenant. On SHEETS, deploy the Apps Script code and use its property access workflow. On SUPABASE, apply the migrations to a local project first, configure Google Auth, then use an isolated Free-tier project for the live smoke test.

1. As owner/manager, create a property, unit, and property access code/invitation. Keep the code private and share it only with the test tenant.
2. As tenant, sign in, submit the access request, and verify that it remains pending.
3. As owner/manager, open **Access & payments**, inspect the request, assign a unit and lease/rent dates/amount, billing day, and deposit, then approve. Repeat with a separate request and decline with a reason.
4. As tenant, verify the pending/approved/declined state. After approval, open **Dues** and **Pay**, choose one or more charges, submit a partial or full proof, and verify the confirmation message says approval is required.
5. As owner/manager, filter the review queue by status, tenant ID, and month. Inspect the proof, check the amount-mismatch and duplicate indicators, open the attachment, then approve or decline with a reason. Verify approval creates one payment; verify decline lets the tenant submit a replacement proof.
6. Record a manual cash payment and inspect its receipt. Void it with a reason and confirm the audit entry is recorded and outstanding dues reopen. Check the in-app notification list; on Android 13+, grant notification permission from **Account** to receive local approve/decline alerts.
7. As owner/manager, open **Tenant payment details**, set a static QR payload and instructions, and save. As tenant, open **Pay**, confirm the QR/instructions and copyable amount/reference text, then verify the app still says the landlord must approve proof before payment is confirmed.
8. As tenant, open **History**, inspect an issued invoice and use **View / share invoice PDF**. Verify the PDF content and share target on-device. Supabase returns matching charge lines when their totals equal the invoice total; otherwise it shows a single invoice-total line.

Do not treat a proof reference or uploaded file as a confirmed payment. Manual payment voiding, complete pending/approved/declined filters, and Android local-notification delivery remain unverified/incomplete.

Cloud and device checks above are manual. The connected Android test needs an emulator/device and the Supabase script needs Docker Desktop. Do not use real financial or tenant information. Never enable billing or add a payment method for testing.

## Automated checks

From the repository root:

```powershell
Push-Location backend\apps-script
npm test
Pop-Location
.\gradlew.bat lint testDebugUnitTest assembleDebug
.\gradlew.bat connectedDebugAndroidTest
.\scripts\test-local-supabase.ps1
.\scripts\secret_scan.ps1
```

The local Supabase test script starts and then stops its local stack; run it only when Docker Desktop is available and the local stack may safely be reset. A connected Android test requires an emulator/device. Test output is evidence only for the run recorded in the handoff; passing a build is not live-backend verification.

## Bug notes

- Device/model and Android version:
- Backend provider and account role:
- Steps to reproduce:
- Expected:
- Actual:
- Screenshot/log excerpt (remove account identifiers and tokens):
