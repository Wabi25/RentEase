# Stage 5 implementation decisions

- Each app session has exactly one selected backend: `DEMO`, `SHEETS`, or `SUPABASE`. The default is `DEMO`; debug builds show the active provider. Switching providers signs the account out and does not copy or synchronize data between backends.
- Cache databases are partitioned by provider and account scope. Existing cache databases are not cleared when another provider is selected.
- DEMO data and actions are local seeded examples, not real tenant records. DEMO is the recommended first-run walkthrough and requires no cloud configuration.
- Proof images are resized to a 1600 px maximum long edge and encoded as JPEG at approximately 75% quality, reducing quality/dimensions further when needed to stay strictly below 2 MiB. PDF files are not transformed; accepted types are JPEG, PNG, and PDF.
- Proof submissions use client request IDs and file SHA-256 hashes. Backend approval/rejection remains server-authorized; client UI permissions are not the security boundary.
- A declined proof remains in history and a tenant may submit a new proof referring to the rejected proof. Proofs are never auto-confirmed from a reference number or image.
- Owners can configure one static QR payload and payment instructions; tenants can view/copy these details and open issued invoices as PDFs. This is not a payment processor or confirmation mechanism: payments become confirmed only after a manager approves a proof.
- The Supabase tenant invoice endpoint currently maps the Stage 0 invoice schema into the portal contract with default PHP currency and no invoice-line detail. It is not full parity with the Sheets invoice model.
- Manual payment voiding, complete review filters, and Android local-notification delivery are not implemented end-to-end in this branch.
- Late-fee fields are stored for future use; no late-fee calculation or automation is enabled in Stage 5.
- A CSV export/import migration from Sheets to Supabase is deferred. This build does not move records between backends.
- A JVM contract test currently exercises DEMO behavior; Apps Script endpoint tests exercise SHEETS behavior. Matching behavior tests against a local Supabase server, Compose tests for the full tenant/request/review flow, and Supabase live/storage integration tests remain incomplete. The current pgTAP assertions cover migration surfaces, not end-to-end behavior.
- Supabase backend behavior and live OAuth/Storage integration are not considered verified until the local database/storage tests and a configured real project have passed.
