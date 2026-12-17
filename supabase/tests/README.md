# Local Supabase tests

From the repository root, run `.\scripts\test-local-supabase.ps1` on Windows. The script starts the local Supabase stack, **resets the local database**, runs the pgTAP suite and Storage API integration checks, then stops the stack in `finally`. The reset discards data in the local Supabase database.

The Storage API test creates temporary local Auth users, a property, tenant memberships, proof rows, and two Storage objects. It checks each tenant's own listing and download as positive controls, then verifies that tenant A cannot list or download tenant B's object. Test fixtures are deleted after the checks. The test reads the local anon and service-role keys from `supabase status` into process memory only; it does not print or persist them and refuses any API URL that is not loopback.

The API-level checks exercise the local Storage service in addition to the pgTAP assertions on `storage.objects` row visibility. They do not contact a hosted Supabase project.
