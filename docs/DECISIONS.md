# Stage 5 implementation decisions

- Each app session has exactly one selected backend: `DEMO`, `SHEETS`, or `SUPABASE`. The default is `DEMO`; debug builds show the active provider. Switching providers signs the account out and does not copy or synchronize data between backends.
- Cache databases are partitioned by provider and account scope. Existing cache databases are not cleared when another provider is selected.
- DEMO data and actions are local seeded examples, not real tenant records. DEMO is the recommended first-run walkthrough and requires no cloud configuration.
- Proof images are resized to a 1600 px maximum long edge and encoded as JPEG at approximately 75% quality, reducing quality/dimensions further when needed to stay strictly below 2 MiB. PDF files are not transformed; accepted types are JPEG, PNG, and PDF.
- Proof submissions use client request IDs and file SHA-256 hashes. Backend approval/rejection remains server-authorized; client UI permissions are not the security boundary.
- A declined proof remains in history and a tenant may submit a new proof referring to the rejected proof. Proofs are never auto-confirmed from a reference number or image.
- Owners can configure one static QR payload and payment instructions; tenants can view/copy these details and open issued invoices as PDFs. This is not a payment processor or confirmation mechanism: payments become confirmed only after a manager approves a proof.
- The Supabase tenant invoice endpoint derives line details from non-deleted charges matching the invoice tenant, lease, and due date when those charge totals match the invoice amount. If no exact charge match exists, it returns one `Invoice total` line so the PDF remains consistent with the stored invoice total; this is not full source-line parity with Sheets.
- Payment reviews can be filtered by status, tenant ID, and month. Voiding requires a reason, reverses active allocations, and writes an audit record on each backend.
- Tenant approval/decline alerts are available in-app and as local Android notifications. Android 13+ users grant notification permission from Account.
- Late-fee fields are stored for future use. Existing Apps Script billing triggers are removed when the maintenance setup function is run; the retained legacy handler is a no-op.
- A CSV export/import migration from Sheets to Supabase is deferred. This build does not move records between backends.
- The JVM contract suite runs the same endpoint contract scenarios against DEMO and explicit Sheets/Supabase wire fakes. Apps Script endpoint tests exercise SHEETS behavior. Supabase behavior is covered by pgTAP/RLS and Storage API tests when run against local Supabase; the current environment could not start Docker, so those results are unverified.
- Real Apps Script deployment, Supabase OAuth/Storage, real Google sign-in, and invoice PDF rendering/sharing on a physical device require user configuration and on-device verification.
