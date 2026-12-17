# Stage 0 architecture

## Boundaries

- `domain/model` defines serializable rental records; `domain/repository` declares the Property, Tenant, Lease, Charge, Invoice, Payment, Proof, Report, Notification, Auth, and File contracts.
- `data/local` stores records in a Room cache partitioned by authenticated account ID and exposes local `Flow`s only for the active account. Sync cursors are partitioned the same way. Writes create a client mutation UUID and remain pending while offline; soft deletes are represented by `deleted_at`.
- `data/remote` calls Supabase Auth, PostgREST, and private Storage with the publishable/anon key plus the current user's access token. The app has no service-role credential.
- `data/sync` pushes pending mutations, pulls timestamp deltas in pages, retains local edits when the server version is unchanged, and applies the server version on a conflict. `RentalSyncCoordinator.conflicts` exposes user-facing conflict messages to the later UI layer.
- Android BuildConfig values are read only from root `.env.local`; that file is ignored. Supabase session tokens are encrypted with an Android Keystore AES-GCM key before local persistence.

## Sync contract

Room is the UI's source of truth; remote reads do not replace the local repository API. Each row has a UUID and a new `client_mutation_id` per local mutation. Postgres records accepted mutation IDs, updates `updated_at` on the server, and rejects duplicate mutation IDs. Updates compare the cached server `updated_at`; if the server has advanced, the server payload replaces that pending local copy and a `SyncConflict` event is emitted. Soft-delete mutations sync like other row updates.

The delta cursor intentionally re-reads a one-second overlap to avoid dropping rows that share a timestamp. Replays are safe because each row is keyed by its UUID. Failed HTTP requests and malformed server responses remain errors; callers must surface them rather than marking the cache synchronized.

## Identity and file security

Google Credential Manager is expected to provide a Google ID token; `SupabaseAuthRepository` exchanges it with Supabase Auth and keeps Supabase access/refresh tokens in the Android Keystore-backed session store. The account setup guide covers the OAuth client IDs and callback. No Google client secret is packaged in Android.

The `rental-proofs` bucket is private. A tenant can upload only a pending proof associated with their own membership, and Storage object paths must match that proof. Stage 5 caps objects at 2 MiB and restricts them to JPEG, PNG, or PDF. Row-level policies scope proof metadata and object access to the tenant or property staff.

## Stage boundary

The modular Android app retains its Stage 1–4 workflows and adds Stage 5 provider selection, DEMO flows, tenant proof review/payment UI, and Supabase client integration. DEMO is local seeded data; SHEETS and SUPABASE each use their own backend and account-scoped cache. There is no cross-provider sync or migration. Live OAuth, hosted database/storage policies, and device behavior still require manual verification. FCM push and scheduled reminders remain deferred; local/in-app notification behavior is not a substitute for push delivery.
