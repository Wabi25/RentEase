begin;

select plan(14);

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

select * from finish();
rollback;
