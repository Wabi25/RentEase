# Stage 0 data model

All monetary amounts use PostgreSQL `numeric(12,2)`; application code uses decimal strings and `BigDecimal`, never binary floating-point money. Event times are `timestamptz` (stored as UTC instants); rental calendar dates use `date` and property display defaults to `Asia/Manila`.

| Entity | Purpose and key relationships |
|---|---|
| `profiles` | Auth user display profile; users may read/update only their own profile fields. |
| `account_memberships` | Owner, manager, accountant, or tenant role scoped to one owner; a tenant role must reference that owner's tenant row. |
| `properties` | Owner-managed rental properties. |
| `tenants` | Tenant contact details scoped to an owner and property. |
| `leases` | Tenant/property relationship, rent amount, dates, and due day. |
| `charges` | Dated receivable for a tenant and lease. |
| `invoices` | Numbered tenant/lease invoice with amount and status. |
| `payments` | Recorded payment with a client UUID and method. `record_payment` atomically allocates a payment to the oldest outstanding charges. |
| `payment_allocations` | Exact per-payment, per-charge allocation rows. |
| `proofs` | Tenant-submitted private file metadata and review status. |
| `reports` | Owner-scoped JSON report snapshots for statements, aging, and collection summaries. |
| `notifications` | Owner-created notification metadata; recipient access is restricted to that user or linked tenant. |
| `tenant_invites` | Owner-only invite metadata. Only the authenticated, matching email can accept a valid unexpired token through `accept_tenant_invite`; invite tokens are stored as SHA-256 hashes. |
| `client_mutations` | Private idempotency ledger keyed by owner and client mutation UUID; clients have no direct access. |

Business rows use UUID primary keys, `owner_id`, `updated_at`, nullable `deleted_at`, and `client_mutation_id`. Composite foreign keys prevent cross-owner property/tenant/lease/payment relationships. RLS is enabled on every application table and Storage objects; policies default to denial unless the role and owner/tenant relationship match.

`charge_balances` and `tenant_aging` are security-invoker views so underlying row policies remain in force. Payment allocation is server-transactional; the client-side `RentalAccounting` implementation mirrors FIFO allocation for preview and unit testing, not as the authoritative ledger.
