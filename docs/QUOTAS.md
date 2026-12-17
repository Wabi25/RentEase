# Free-tier usage findings

Verified against vendor documentation on **2026-12-10**. Limits and pricing change; re-check the linked pages and the project dashboard before account setup or scheduling. No cloud project was created or modified for this review.

## Supabase Free

The current pricing page lists $0/month, at most 2 active projects, project pausing after 1 week of inactivity, 500 MB database size, 50,000 monthly active users, 5 GB uncached egress, 5 GB cached egress, 1 GB Storage, a 50 MB maximum upload, and 500,000 Edge Function invocations. The Edge Functions limits page lists 256 MB worker memory, 2 seconds CPU time, and a 150-second Free-plan wall-clock limit. Free-plan logs have 1-day retention and 1 GB included log ingestion.

The Stage 5 proof bucket is capped at **2 MiB per file** and accepts JPEG, PNG, and PDF. This application limit does not increase the account quota.

Supabase Cron documentation describes PostgreSQL schedules from every second up to yearly schedules, but does not state a plan-specific Cron limit; the current Free pricing comparison does not enumerate Cron. The official pages do not show that Free requires GitHub Actions for scheduling, so no scheduled GitHub Actions fallback was added. Confirm Cron availability in the project dashboard before enabling scheduled jobs. No keep-alive schedule should be used to circumvent the Free-plan inactivity pause.

## Firebase Spark

Firebase's pricing page lists Firebase Cloud Messaging as **no-cost** on the Spark plan and states that Spark does not require a payment method. RentEase uses Firebase only for FCM. Firebase Auth, Cloud Functions, Firestore, and Firebase Storage are not used; no Firebase Admin credential is included.

## GitHub Actions

GitHub documents standard hosted runner usage as free for public repositories; private repository included minutes and storage depend on the account plan, and additional eligible usage can be billed. This repository is public, but no scheduled workflow is needed based on the Supabase Cron documentation above.

## Official sources

- [Supabase pricing](https://supabase.com/pricing)
- [Supabase Cron](https://supabase.com/docs/guides/cron)
- [Supabase Edge Function limits](https://supabase.com/docs/guides/functions/limits)
- [Supabase Storage access control](https://supabase.com/docs/guides/storage/security/access-control)
- [Firebase pricing](https://firebase.google.com/pricing)
- [GitHub Actions billing and usage](https://docs.github.com/en/actions/concepts/billing-and-usage)
