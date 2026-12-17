begin;

select plan(29);

insert into auth.users (
    id, aud, role, email, encrypted_password, email_confirmed_at,
    created_at, updated_at, raw_app_meta_data, raw_user_meta_data
)
values (
    '00000000-0000-4000-8000-000000000901', 'authenticated', 'authenticated',
    'void-owner@example.test', '', now(), now(), now(),
    '{"provider":"email","providers":["email"]}'::jsonb, '{}'::jsonb
);
insert into public.properties (id, owner_id, name, address)
values (
    '00000000-0000-4000-8000-000000000902',
    '00000000-0000-4000-8000-000000000901',
    'Void test property', 'Test address'
);
insert into public.tenants (id, owner_id, property_id, name, email)
values (
    '00000000-0000-4000-8000-000000000903',
    '00000000-0000-4000-8000-000000000901',
    '00000000-0000-4000-8000-000000000902',
    'Void test tenant', 'void-tenant@example.test'
);
insert into public.leases (
    id, owner_id, property_id, tenant_id, rent_amount, starts_on, due_day
)
values (
    '00000000-0000-4000-8000-000000000904',
    '00000000-0000-4000-8000-000000000901',
    '00000000-0000-4000-8000-000000000902',
    '00000000-0000-4000-8000-000000000903',
    100, current_date, 1
);
insert into public.charges (
    id, owner_id, tenant_id, lease_id, description, amount, due_date
)
values (
    '00000000-0000-4000-8000-000000000905',
    '00000000-0000-4000-8000-000000000901',
    '00000000-0000-4000-8000-000000000903',
    '00000000-0000-4000-8000-000000000904',
    'December rent', 100, current_date
);
insert into public.payments (
    id, owner_id, tenant_id, lease_id, amount, method, paid_at
)
values (
    '00000000-0000-4000-8000-000000000906',
    '00000000-0000-4000-8000-000000000901',
    '00000000-0000-4000-8000-000000000903',
    '00000000-0000-4000-8000-000000000904',
    100, 'cash', now()
);
insert into public.payment_allocations (
    owner_id, tenant_id, payment_id, charge_id, amount
)
values (
    '00000000-0000-4000-8000-000000000901',
    '00000000-0000-4000-8000-000000000903',
    '00000000-0000-4000-8000-000000000906',
    '00000000-0000-4000-8000-000000000905',
    100
);

select ok(to_regclass('public.units') is not null, 'units table exists');
select ok(to_regclass('public.property_access_codes') is not null, 'property access codes exist');
select ok(to_regclass('public.tenant_access_requests') is not null, 'tenant access requests exist');
select ok(to_regclass('public.proof_files') is not null, 'proof file metadata exists');
select ok(to_regclass('public.audit_logs') is not null, 'audit log exists');
select ok(to_regclass('public.tenant_payment_details') is not null, 'tenant payment details exist');
select ok(to_regprocedure('public.rentease_api(text,uuid,jsonb,uuid)') is not null, 'Stage 5 RPC exists');
select ok(
    (select c.relrowsecurity from pg_class c where c.oid = 'public.proof_files'::regclass),
    'proof file metadata has row-level security enabled'
);
select ok(
    (select c.relrowsecurity from pg_class c where c.oid = 'public.tenant_payment_details'::regclass),
    'tenant payment details have row-level security enabled'
);
select ok(
    exists (
        select 1 from pg_policies
        where schemaname = 'public'
          and tablename = 'tenant_payment_details'
          and policyname = 'tenant_payment_details_related_read'
    ),
    'tenant payment details are restricted to related property accounts'
);
select ok(
    exists (
        select 1 from pg_policies
        where schemaname = 'public'
          and tablename = 'tenant_payment_details'
          and policyname = 'tenant_payment_details_manager_write'
    ),
    'only authorized property managers can change payment details'
);
select is(
    (select b.file_size_limit from storage.buckets b where b.id = 'rental-proofs'),
    2097152::bigint,
    'proof bucket is capped at 2 MiB'
);
select ok(
    not has_table_privilege('authenticated', 'public.property_access_codes', 'SELECT'),
    'authenticated clients cannot enumerate access-code hashes'
);
select ok(
    not has_table_privilege('authenticated', 'public.api_idempotency', 'SELECT'),
    'authenticated clients cannot read idempotency records'
);
select has_column('public', 'payments', 'status', 'payments retain posted or void status');
select has_column('public', 'payments', 'void_reason', 'payments retain the required void reason');

set local role authenticated;
select set_config('request.jwt.claim.sub', '00000000-0000-4000-8000-000000000901', true);
select set_config(
    'request.jwt.claims',
    '{"sub":"00000000-0000-4000-8000-000000000901","role":"authenticated","email":"void-owner@example.test"}',
    true
);
select is(
    public.rentease_api(
        'voidPayment',
        '00000000-0000-4000-8000-000000000902',
        '{"paymentId":"00000000-0000-4000-8000-000000000906","reason":"Duplicate entry"}'::jsonb,
        '00000000-0000-4000-8000-000000000907'
    ) -> 'data' ->> 'status',
    'VOID',
    'owner can void a posted payment through the authorized RPC'
);
select is(
    (select status from public.payments where id = '00000000-0000-4000-8000-000000000906'),
    'void',
    'voided payment keeps an auditable status'
);
select is(
    (select void_reason from public.payments where id = '00000000-0000-4000-8000-000000000906'),
    'Duplicate entry',
    'void reason is stored on the payment'
);
select is(
    (select outstanding from public.charge_balances where charge_id = '00000000-0000-4000-8000-000000000905'),
    100.00::numeric,
    'voiding payment reverses its allocation from the charge balance'
);
select is(
    (select count(*)::integer from public.audit_logs
     where event_type = 'payment_voided' and target_id = '00000000-0000-4000-8000-000000000906'),
    1,
    'void action is recorded in the audit log'
);
select throws_ok(
    $$select public.rentease_api(
        'voidPayment',
        '00000000-0000-4000-8000-000000000902',
        '{"paymentId":"00000000-0000-4000-8000-000000000906","reason":"Duplicate entry"}'::jsonb,
        '00000000-0000-4000-8000-000000000908'
    )$$,
    '22023',
    null,
    'a void payment cannot be voided a second time'
);
reset role;

insert into public.charges (
    id, owner_id, tenant_id, lease_id, description, amount, due_date
)
values
    (
        '00000000-0000-4000-8000-000000000911',
        '00000000-0000-4000-8000-000000000901',
        '00000000-0000-4000-8000-000000000903',
        '00000000-0000-4000-8000-000000000904',
        'Oldest rent', 40, current_date - 2
    ),
    (
        '00000000-0000-4000-8000-000000000912',
        '00000000-0000-4000-8000-000000000901',
        '00000000-0000-4000-8000-000000000903',
        '00000000-0000-4000-8000-000000000904',
        'Next oldest rent', 70, current_date - 1
    );
set local role authenticated;
select set_config('request.jwt.claim.sub', '00000000-0000-4000-8000-000000000901', true);
select set_config(
    'request.jwt.claims',
    '{"sub":"00000000-0000-4000-8000-000000000901","role":"authenticated","email":"void-owner@example.test"}',
    true
);
select lives_ok(
    $$select public.record_payment(
        '00000000-0000-4000-8000-000000000913',
        '00000000-0000-4000-8000-000000000901',
        '00000000-0000-4000-8000-000000000903',
        '00000000-0000-4000-8000-000000000904',
        50, 'cash', now(),
        '00000000-0000-4000-8000-000000000914'
    )$$,
    'payment allocation runs against oldest outstanding charges'
);
select is(
    (select amount from public.payment_allocations
     where payment_id = '00000000-0000-4000-8000-000000000913'
       and charge_id = '00000000-0000-4000-8000-000000000911'),
    40.00::numeric,
    'oldest charge is allocated first'
);
select is(
    (select amount from public.payment_allocations
     where payment_id = '00000000-0000-4000-8000-000000000913'
       and charge_id = '00000000-0000-4000-8000-000000000912'),
    10.00::numeric,
    'remaining payment amount flows to the next oldest charge'
);
reset role;

insert into auth.users (
    id, aud, role, email, encrypted_password, email_confirmed_at,
    created_at, updated_at, raw_app_meta_data, raw_user_meta_data
)
values (
    '00000000-0000-4000-8000-000000000909', 'authenticated', 'authenticated',
    'void-tenant@example.test', '', now(), now(), now(),
    '{"provider":"email","providers":["email"]}'::jsonb, '{}'::jsonb
);
insert into public.account_memberships (owner_id, user_id, role, tenant_id)
values (
    '00000000-0000-4000-8000-000000000901',
    '00000000-0000-4000-8000-000000000909',
    'tenant',
    '00000000-0000-4000-8000-000000000903'
);
insert into public.invoices (
    id, owner_id, tenant_id, lease_id, invoice_number, amount_due, due_date
)
values (
    '00000000-0000-4000-8000-000000000915',
    '00000000-0000-4000-8000-000000000901',
    '00000000-0000-4000-8000-000000000903',
    '00000000-0000-4000-8000-000000000904',
    'INV-TENANT-1', 100, current_date
);
insert into public.tenant_access_requests (
    id, owner_id, property_id, user_id, email, name
)
values (
    '00000000-0000-4000-8000-000000000910',
    '00000000-0000-4000-8000-000000000901',
    '00000000-0000-4000-8000-000000000902',
    '00000000-0000-4000-8000-000000000909',
    'void-tenant@example.test', 'Void test tenant'
);
set local role authenticated;
select set_config('request.jwt.claim.sub', '00000000-0000-4000-8000-000000000909', true);
select set_config(
    'request.jwt.claims',
    '{"sub":"00000000-0000-4000-8000-000000000909","role":"authenticated","email":"void-tenant@example.test"}',
    true
);
select is(
    public.rentease_api(
        'requestAccess',
        '00000000-0000-4000-8000-000000000902',
        '{"operation":"status","requestId":"00000000-0000-4000-8000-000000000910"}'::jsonb
    ) -> 'data' ->> 'status',
    'PENDING',
    'tenant can poll their own access-request status without creating another request'
);
select is(
    public.rentease_api(
        'listMyInvoices',
        '00000000-0000-4000-8000-000000000902',
        '{}'::jsonb
    ) -> 'data' -> 'records' -> 'invoiceLines' -> 0 ->> 'description',
    'December rent',
    'tenant invoice response includes the matching charge line'
);
select is(
    (public.rentease_api(
        'listMyInvoices',
        '00000000-0000-4000-8000-000000000902',
        '{}'::jsonb
    ) -> 'data' -> 'records' -> 'invoiceLines' -> 0 ->> 'amountMinor')::bigint,
    10000::bigint,
    'tenant invoice line amount matches the source charge'
);
select set_config('request.jwt.claim.sub', '00000000-0000-4000-8000-000000000901', true);
select set_config(
    'request.jwt.claims',
    '{"sub":"00000000-0000-4000-8000-000000000901","role":"authenticated","email":"void-owner@example.test"}',
    true
);
select throws_ok(
    $$select public.rentease_api(
        'requestAccess',
        '00000000-0000-4000-8000-000000000902',
        '{"operation":"status","requestId":"00000000-0000-4000-8000-000000000910"}'::jsonb
    )$$,
    'P0002',
    null,
    'another property user cannot read the tenant access-request status'
);
reset role;

select * from finish();
rollback;
