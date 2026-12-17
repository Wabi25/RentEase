begin;
select plan(38);

insert into auth.users (
    id, aud, role, email, encrypted_password, email_confirmed_at,
    created_at, updated_at, raw_app_meta_data, raw_user_meta_data
)
values
    (
        '00000000-0000-4000-8000-000000000001', 'authenticated', 'authenticated',
        'owner-a@example.test', '', now(), now(), now(),
        '{"provider":"email","providers":["email"]}'::jsonb, '{}'::jsonb
    ),
    (
        '00000000-0000-4000-8000-000000000002', 'authenticated', 'authenticated',
        'owner-b@example.test', '', now(), now(), now(),
        '{"provider":"email","providers":["email"]}'::jsonb, '{}'::jsonb
    ),
    (
        '00000000-0000-4000-8000-000000000003', 'authenticated', 'authenticated',
        'tenant-a@example.test', '', now(), now(), now(),
        '{"provider":"email","providers":["email"]}'::jsonb, '{}'::jsonb
    ),
    (
        '00000000-0000-4000-8000-000000000004', 'authenticated', 'authenticated',
        'manager-a@example.test', '', now(), now(), now(),
        '{"provider":"email","providers":["email"]}'::jsonb, '{}'::jsonb
    ),
    (
        '00000000-0000-4000-8000-000000000005', 'authenticated', 'authenticated',
        'tenant-b@example.test', '', now(), now(), now(),
        '{"provider":"email","providers":["email"]}'::jsonb, '{}'::jsonb
    );

insert into public.properties (id, owner_id, name, address, client_mutation_id)
values
    (
        '00000000-0000-4000-8000-000000000101',
        '00000000-0000-4000-8000-000000000001',
        'Owner A home', 'A address',
        '00000000-0000-4000-8000-000000000501'
    ),
    (
        '00000000-0000-4000-8000-000000000102',
        '00000000-0000-4000-8000-000000000002',
        'Owner B home', 'B address',
        '00000000-0000-4000-8000-000000000502'
    ),
    (
        '00000000-0000-4000-8000-000000000103',
        '00000000-0000-4000-8000-000000000001',
        'Owner A second property', 'A second address',
        '00000000-0000-4000-8000-000000000503'
    ),
    (
        '00000000-0000-4000-8000-000000000104',
        '00000000-0000-4000-8000-000000000001',
        'Deleted property', 'Deleted address',
        '00000000-0000-4000-8000-000000000504'
    );
update public.properties
set deleted_at = now(),
    client_mutation_id = '00000000-0000-4000-8000-000000000554'
where id = '00000000-0000-4000-8000-000000000104';

insert into public.tenants (id, owner_id, property_id, name, email, client_mutation_id)
values
    (
        '00000000-0000-4000-8000-000000000201',
        '00000000-0000-4000-8000-000000000001',
        '00000000-0000-4000-8000-000000000101',
        'Tenant A', 'tenant-a@example.test',
        '00000000-0000-4000-8000-000000000511'
    ),
    (
        '00000000-0000-4000-8000-000000000202',
        '00000000-0000-4000-8000-000000000002',
        '00000000-0000-4000-8000-000000000102',
        'Tenant B', 'tenant-b@example.test',
        '00000000-0000-4000-8000-000000000512'
    ),
    (
        '00000000-0000-4000-8000-000000000203',
        '00000000-0000-4000-8000-000000000001',
        '00000000-0000-4000-8000-000000000103',
        'Tenant A account sibling', 'tenant-b@example.test',
        '00000000-0000-4000-8000-000000000513'
    ),
    (
        '00000000-0000-4000-8000-000000000204',
        '00000000-0000-4000-8000-000000000001',
        '00000000-0000-4000-8000-000000000101',
        'Deleted tenant row', 'tenant-a@example.test',
        '00000000-0000-4000-8000-000000000514'
    ),
    (
        '00000000-0000-4000-8000-000000000205',
        '00000000-0000-4000-8000-000000000001',
        '00000000-0000-4000-8000-000000000104',
        'Tenant on deleted property', 'tenant-a@example.test',
        '00000000-0000-4000-8000-000000000515'
    );
update public.tenants
set deleted_at = now(),
    client_mutation_id = '00000000-0000-4000-8000-000000000555'
where id = '00000000-0000-4000-8000-000000000204';

insert into public.account_memberships (owner_id, user_id, role, tenant_id, property_id)
values
    (
        '00000000-0000-4000-8000-000000000001',
        '00000000-0000-4000-8000-000000000003',
        'tenant',
        '00000000-0000-4000-8000-000000000201',
        null
    ),
    (
        '00000000-0000-4000-8000-000000000001',
        '00000000-0000-4000-8000-000000000003',
        'tenant',
        '00000000-0000-4000-8000-000000000204',
        null
    ),
    (
        '00000000-0000-4000-8000-000000000001',
        '00000000-0000-4000-8000-000000000003',
        'tenant',
        '00000000-0000-4000-8000-000000000205',
        null
    ),
    (
        '00000000-0000-4000-8000-000000000001',
        '00000000-0000-4000-8000-000000000005',
        'tenant',
        '00000000-0000-4000-8000-000000000203',
        null
    ),
    (
        '00000000-0000-4000-8000-000000000001',
        '00000000-0000-4000-8000-000000000004',
        'manager',
        null,
        '00000000-0000-4000-8000-000000000101'
    );

insert into public.leases (
    id, owner_id, property_id, tenant_id, rent_amount, starts_on, due_day, client_mutation_id
)
values
    (
        '00000000-0000-4000-8000-000000000301',
        '00000000-0000-4000-8000-000000000001',
        '00000000-0000-4000-8000-000000000101',
        '00000000-0000-4000-8000-000000000201',
        12500.00, current_date - 90, 5,
        '00000000-0000-4000-8000-000000000521'
    ),
    (
        '00000000-0000-4000-8000-000000000302',
        '00000000-0000-4000-8000-000000000002',
        '00000000-0000-4000-8000-000000000102',
        '00000000-0000-4000-8000-000000000202',
        9000.00, current_date - 90, 5,
        '00000000-0000-4000-8000-000000000522'
    ),
    (
        '00000000-0000-4000-8000-000000000303',
        '00000000-0000-4000-8000-000000000001',
        '00000000-0000-4000-8000-000000000103',
        '00000000-0000-4000-8000-000000000203',
        11000.00, current_date - 90, 5,
        '00000000-0000-4000-8000-000000000523'
    ),
    (
        '00000000-0000-4000-8000-000000000304',
        '00000000-0000-4000-8000-000000000001',
        '00000000-0000-4000-8000-000000000101',
        '00000000-0000-4000-8000-000000000201',
        12500.00, current_date - 90, 5,
        '00000000-0000-4000-8000-000000000524'
    );
update public.leases
set deleted_at = now(),
    client_mutation_id = '00000000-0000-4000-8000-000000000556'
where id = '00000000-0000-4000-8000-000000000304';

insert into public.charges (
    id, owner_id, tenant_id, lease_id, description, amount, due_date, client_mutation_id
)
values
    (
        '00000000-0000-4000-8000-000000000401',
        '00000000-0000-4000-8000-000000000001',
        '00000000-0000-4000-8000-000000000201',
        '00000000-0000-4000-8000-000000000301',
        'Older charge', 500.00, current_date - 45,
        '00000000-0000-4000-8000-000000000531'
    ),
    (
        '00000000-0000-4000-8000-000000000402',
        '00000000-0000-4000-8000-000000000001',
        '00000000-0000-4000-8000-000000000201',
        '00000000-0000-4000-8000-000000000301',
        'Recent charge', 600.00, current_date - 10,
        '00000000-0000-4000-8000-000000000532'
    ),
    (
        '00000000-0000-4000-8000-000000000403',
        '00000000-0000-4000-8000-000000000001',
        '00000000-0000-4000-8000-000000000201',
        '00000000-0000-4000-8000-000000000301',
        'Future charge', 100.00, current_date + 5,
        '00000000-0000-4000-8000-000000000533'
    ),
    (
        '00000000-0000-4000-8000-000000000404',
        '00000000-0000-4000-8000-000000000001',
        '00000000-0000-4000-8000-000000000203',
        '00000000-0000-4000-8000-000000000303',
        'Sibling tenant charge', 700.00, current_date - 10,
        '00000000-0000-4000-8000-000000000534'
    ),
    (
        '00000000-0000-4000-8000-000000000405',
        '00000000-0000-4000-8000-000000000001',
        '00000000-0000-4000-8000-000000000201',
        '00000000-0000-4000-8000-000000000301',
        'Deleted charge', 300.00, current_date - 10,
        '00000000-0000-4000-8000-000000000535'
    );
update public.charges
set deleted_at = now(),
    client_mutation_id = '00000000-0000-4000-8000-000000000557'
where id = '00000000-0000-4000-8000-000000000405';

insert into public.invoices (
    id, owner_id, tenant_id, lease_id, invoice_number, amount_due, due_date, client_mutation_id
)
values
    (
        '00000000-0000-4000-8000-000000000601',
        '00000000-0000-4000-8000-000000000001',
        '00000000-0000-4000-8000-000000000203',
        '00000000-0000-4000-8000-000000000303',
        'SIBLING-1', 700.00, current_date,
        '00000000-0000-4000-8000-000000000536'
    ),
    (
        '00000000-0000-4000-8000-000000000602',
        '00000000-0000-4000-8000-000000000001',
        '00000000-0000-4000-8000-000000000201',
        '00000000-0000-4000-8000-000000000301',
        'DELETED-1', 300.00, current_date,
        '00000000-0000-4000-8000-000000000537'
    );
update public.invoices
set deleted_at = now(),
    client_mutation_id = '00000000-0000-4000-8000-000000000558'
where id = '00000000-0000-4000-8000-000000000602';

insert into public.payments (
    id, owner_id, tenant_id, lease_id, amount, method, paid_at, client_mutation_id
)
values
    (
        '00000000-0000-4000-8000-000000000702',
        '00000000-0000-4000-8000-000000000001',
        '00000000-0000-4000-8000-000000000203',
        '00000000-0000-4000-8000-000000000303',
        700.00, 'cash', now(),
        '00000000-0000-4000-8000-000000000538'
    ),
    (
        '00000000-0000-4000-8000-000000000703',
        '00000000-0000-4000-8000-000000000001',
        '00000000-0000-4000-8000-000000000201',
        '00000000-0000-4000-8000-000000000301',
        300.00, 'cash', now(),
        '00000000-0000-4000-8000-000000000539'
    );
update public.payments
set deleted_at = now(),
    client_mutation_id = '00000000-0000-4000-8000-000000000559'
where id = '00000000-0000-4000-8000-000000000703';

insert into public.payment_allocations (
    id, owner_id, tenant_id, payment_id, charge_id, amount, client_mutation_id
)
values
    (
        '00000000-0000-4000-8000-000000000704',
        '00000000-0000-4000-8000-000000000001',
        '00000000-0000-4000-8000-000000000203',
        '00000000-0000-4000-8000-000000000702',
        '00000000-0000-4000-8000-000000000404',
        700.00, '00000000-0000-4000-8000-000000000540'
    ),
    (
        '00000000-0000-4000-8000-000000000705',
        '00000000-0000-4000-8000-000000000001',
        '00000000-0000-4000-8000-000000000201',
        '00000000-0000-4000-8000-000000000703',
        '00000000-0000-4000-8000-000000000405',
        300.00, '00000000-0000-4000-8000-000000000541'
    );
update public.payment_allocations
set deleted_at = now(),
    client_mutation_id = '00000000-0000-4000-8000-000000000560'
where id = '00000000-0000-4000-8000-000000000705';

insert into public.proofs (
    id, owner_id, tenant_id, object_path, mime_type, size_bytes, submitted_by, client_mutation_id, deleted_at
)
values
    (
        '00000000-0000-4000-8000-000000000810',
        '00000000-0000-4000-8000-000000000001',
        '00000000-0000-4000-8000-000000000201',
        '00000000-0000-4000-8000-000000000001/00000000-0000-4000-8000-000000000201/own.png',
        'image/png', 32, '00000000-0000-4000-8000-000000000003',
        '00000000-0000-4000-8000-000000000542', null
    ),
    (
        '00000000-0000-4000-8000-000000000811',
        '00000000-0000-4000-8000-000000000001',
        '00000000-0000-4000-8000-000000000203',
        '00000000-0000-4000-8000-000000000001/00000000-0000-4000-8000-000000000203/sibling.png',
        'image/png', 32, '00000000-0000-4000-8000-000000000005',
        '00000000-0000-4000-8000-000000000543', null
    ),
    (
        '00000000-0000-4000-8000-000000000812',
        '00000000-0000-4000-8000-000000000001',
        '00000000-0000-4000-8000-000000000201',
        '00000000-0000-4000-8000-000000000001/00000000-0000-4000-8000-000000000201/deleted.png',
        'image/png', 32, '00000000-0000-4000-8000-000000000003',
        '00000000-0000-4000-8000-000000000544', now()
    );

insert into storage.objects (id, bucket_id, name, owner, owner_id, metadata)
values
    (
        '00000000-0000-4000-8000-000000000901',
        'rental-proofs',
        '00000000-0000-4000-8000-000000000001/00000000-0000-4000-8000-000000000201/own.png',
        '00000000-0000-4000-8000-000000000003',
        '00000000-0000-4000-8000-000000000003',
        '{"mimetype":"image/png","size":32}'::jsonb
    ),
    (
        '00000000-0000-4000-8000-000000000902',
        'rental-proofs',
        '00000000-0000-4000-8000-000000000001/00000000-0000-4000-8000-000000000203/sibling.png',
        '00000000-0000-4000-8000-000000000005',
        '00000000-0000-4000-8000-000000000005',
        '{"mimetype":"image/png","size":32}'::jsonb
    ),
    (
        '00000000-0000-4000-8000-000000000903',
        'rental-proofs',
        '00000000-0000-4000-8000-000000000001/00000000-0000-4000-8000-000000000201/deleted.png',
        '00000000-0000-4000-8000-000000000003',
        '00000000-0000-4000-8000-000000000003',
        '{"mimetype":"image/png","size":32}'::jsonb
    );

insert into public.notifications (
    id, owner_id, recipient_user_id, tenant_id, kind, client_mutation_id, deleted_at
)
values (
    '00000000-0000-4000-8000-000000000807',
    '00000000-0000-4000-8000-000000000001',
    '00000000-0000-4000-8000-000000000003',
    '00000000-0000-4000-8000-000000000201',
    'general',
    '00000000-0000-4000-8000-000000000545',
    now()
);

insert into public.tenant_invites (
    owner_id, tenant_id, invited_email, token_hash, expires_at, accepted_at, revoked_at
)
values
    (
        '00000000-0000-4000-8000-000000000002',
        '00000000-0000-4000-8000-000000000202',
        'tenant-b@example.test',
        pg_catalog.encode(extensions.digest(repeat('x', 32), 'sha256'), 'hex'),
        now() + interval '1 day', null, null
    ),
    (
        '00000000-0000-4000-8000-000000000001',
        '00000000-0000-4000-8000-000000000201',
        'tenant-a@example.test',
        pg_catalog.encode(extensions.digest(repeat('v', 32), 'sha256'), 'hex'),
        now() + interval '1 day', null, null
    ),
    (
        '00000000-0000-4000-8000-000000000001',
        '00000000-0000-4000-8000-000000000201',
        'tenant-a@example.test',
        pg_catalog.encode(extensions.digest(repeat('u', 32), 'sha256'), 'hex'),
        now() + interval '1 day', now(), null
    ),
    (
        '00000000-0000-4000-8000-000000000001',
        '00000000-0000-4000-8000-000000000201',
        'tenant-a@example.test',
        pg_catalog.encode(extensions.digest(repeat('e', 32), 'sha256'), 'hex'),
        now() - interval '1 day', null, null
    ),
    (
        '00000000-0000-4000-8000-000000000001',
        '00000000-0000-4000-8000-000000000201',
        'tenant-a@example.test',
        pg_catalog.encode(extensions.digest(repeat('r', 32), 'sha256'), 'hex'),
        now() + interval '1 day', null, now()
    );

select ok(
    (
        select bool_and(c.relrowsecurity)
        from pg_catalog.pg_class c
        join pg_catalog.pg_namespace n on n.oid = c.relnamespace
        where n.nspname = 'public'
          and c.relkind = 'r'
          and c.relname in (
              'profiles', 'account_memberships', 'properties', 'tenants', 'leases',
              'charges', 'invoices', 'payments', 'payment_allocations', 'proofs',
              'reports', 'notifications', 'tenant_invites', 'client_mutations'
          )
    ),
    'RLS is enabled on every public application table'
);
select ok(
    (select c.relrowsecurity from pg_catalog.pg_class c where c.oid = 'storage.objects'::regclass),
    'RLS is enabled on Storage objects'
);

set local role authenticated;
select set_config('request.jwt.claim.sub', '00000000-0000-4000-8000-000000000001', true);
select set_config('request.jwt.claims', '{"sub":"00000000-0000-4000-8000-000000000001","role":"authenticated","email":"owner-a@example.test"}', true);
select is(
    (select count(*)::integer from public.properties where deleted_at is null),
    2,
    'owner sees only own property'
);
select is(
    (select count(*)::integer from public.properties where id = '00000000-0000-4000-8000-000000000102'),
    0,
    'owner cannot read another owner property'
);
select is(
    (select count(*)::integer from public.tenant_invites where owner_id = '00000000-0000-4000-8000-000000000002'),
    0,
    'owner cannot read another owner invite'
);

select set_config('request.jwt.claim.sub', '00000000-0000-4000-8000-000000000003', true);
select set_config('request.jwt.claims', '{"sub":"00000000-0000-4000-8000-000000000003","role":"authenticated","email":"tenant-a@example.test"}', true);
select is((select count(*)::integer from public.properties), 1, 'tenant sees assigned property');
select is(
    (select count(*)::integer from public.properties where id = '00000000-0000-4000-8000-000000000102'),
    0,
    'tenant cannot read unrelated property'
);
select is((select count(*)::integer from public.tenant_invites), 0, 'tenant cannot list invitation tokens');
select lives_ok(
    $test$insert into public.proofs (owner_id, tenant_id, object_path, mime_type, size_bytes)
          values (
              '00000000-0000-4000-8000-000000000001',
              '00000000-0000-4000-8000-000000000201',
              '00000000-0000-4000-8000-000000000001/00000000-0000-4000-8000-000000000201/proof.png',
              'image/png',
              32
          )$test$,
    'tenant can submit own pending proof'
);
select is(
    (select count(*)::integer from public.proofs where object_path like '%/proof.png'),
    1,
    'tenant can read own submitted proof'
);
select throws_ok(
    $test$insert into public.proofs (owner_id, tenant_id, object_path, mime_type, size_bytes)
          values (
              '00000000-0000-4000-8000-000000000002',
              '00000000-0000-4000-8000-000000000202',
              '00000000-0000-4000-8000-000000000002/00000000-0000-4000-8000-000000000202/forbidden.png',
              'image/png',
              32
          )$test$,
    '42501',
    null,
    'tenant cannot submit proof for another account'
);
select throws_ok(
    $$select public.accept_tenant_invite(repeat('x', 32))$$,
    '42501',
    null,
    'invite acceptance fails for a different authenticated email'
);
select throws_ok(
    $test$insert into public.tenant_invites (owner_id, tenant_id, invited_email, token_hash, expires_at)
          values (
              '00000000-0000-4000-8000-000000000001',
              '00000000-0000-4000-8000-000000000201',
              'tenant-a@example.test',
              'tenant-must-not-create-invite',
              now() + interval '1 day'
          )$test$,
    '42501',
    null,
    'tenant cannot create invitations'
);

select set_config('request.jwt.claim.sub', '00000000-0000-4000-8000-000000000004', true);
select set_config('request.jwt.claims', '{"sub":"00000000-0000-4000-8000-000000000004","role":"authenticated","email":"manager-a@example.test"}', true);
select is((select count(*)::integer from public.properties), 1, 'manager sees only assigned property');
select is(
    (select count(*)::integer from public.properties where id = '00000000-0000-4000-8000-000000000103'),
    0,
    'manager cannot read another property owned by the same account'
);
select is(
    (select count(*)::integer from public.charges where id = '00000000-0000-4000-8000-000000000404'),
    0,
    'manager cannot read charges for another assigned property'
);

select set_config('request.jwt.claim.sub', '00000000-0000-4000-8000-000000000003', true);
select set_config('request.jwt.claims', '{"sub":"00000000-0000-4000-8000-000000000003","role":"authenticated","email":"tenant-a@example.test"}', true);
select is(
    (
        (select count(*) from public.tenants where id = '00000000-0000-4000-8000-000000000203')
        + (select count(*) from public.leases where id = '00000000-0000-4000-8000-000000000303')
        + (select count(*) from public.charges where id = '00000000-0000-4000-8000-000000000404')
        + (select count(*) from public.invoices where id = '00000000-0000-4000-8000-000000000601')
        + (select count(*) from public.payments where id = '00000000-0000-4000-8000-000000000702')
        + (select count(*) from public.payment_allocations where id = '00000000-0000-4000-8000-000000000704')
        + (select count(*) from public.proofs where id = '00000000-0000-4000-8000-000000000811')
    )::integer,
    0,
    'tenant cannot read another tenant''s rows'
);
select lives_ok(
    $test$update public.proofs
          set status = 'accepted',
              client_mutation_id = '00000000-0000-4000-8000-000000000546'
          where id = '00000000-0000-4000-8000-000000000810'$test$,
    'tenant cannot approve their own proof'
);
select is(
    (select count(*)::integer from public.proofs where id = '00000000-0000-4000-8000-000000000810' and status = 'pending'),
    1,
    'tenant proof status remains pending after approval attempt'
);
select lives_ok(
    $test$update public.proofs
          set status = 'rejected',
              client_mutation_id = '00000000-0000-4000-8000-000000000547'
          where id = '00000000-0000-4000-8000-000000000810'$test$,
    'tenant cannot edit their own proof status'
);
select is(
    (select count(*)::integer from public.proofs where id = '00000000-0000-4000-8000-000000000810' and status = 'pending'),
    1,
    'tenant proof status remains pending after edit attempt'
);
select is(
    (
        select count(*)::integer from storage.objects
        where bucket_id = 'rental-proofs'
          and name = '00000000-0000-4000-8000-000000000001/00000000-0000-4000-8000-000000000201/own.png'
    ),
    1,
    'tenant can list their own proof object metadata'
);
select is(
    (
        select count(*)::integer from storage.objects
        where bucket_id = 'rental-proofs'
          and name = '00000000-0000-4000-8000-000000000001/00000000-0000-4000-8000-000000000203/sibling.png'
    ),
    0,
    'tenant cannot list another tenant''s proof object metadata'
);
select lives_ok(
    $$select public.accept_tenant_invite(repeat('v', 32))$$,
    'tenant can accept a matching unexpired invite'
);
select throws_ok(
    $$select public.accept_tenant_invite(repeat('v', 32))$$,
    '42501',
    null,
    'used invite cannot be accepted again'
);
select throws_ok(
    $$select public.accept_tenant_invite(repeat('u', 32))$$,
    '42501',
    null,
    'previously accepted invite cannot be used'
);
select throws_ok(
    $$select public.accept_tenant_invite(repeat('e', 32))$$,
    '42501',
    null,
    'expired invite cannot be accepted'
);
select throws_ok(
    $$select public.accept_tenant_invite(repeat('r', 32))$$,
    '42501',
    null,
    'revoked invite cannot be accepted'
);
select is(
    (
        (select count(*) from public.tenants where id = '00000000-0000-4000-8000-000000000204')
        + (select count(*) from public.properties where id = '00000000-0000-4000-8000-000000000104')
        + (select count(*) from public.leases where id = '00000000-0000-4000-8000-000000000304')
        + (select count(*) from public.charges where id = '00000000-0000-4000-8000-000000000405')
        + (select count(*) from public.invoices where id = '00000000-0000-4000-8000-000000000602')
        + (select count(*) from public.payments where id = '00000000-0000-4000-8000-000000000703')
        + (select count(*) from public.payment_allocations where id = '00000000-0000-4000-8000-000000000705')
        + (select count(*) from public.proofs where id = '00000000-0000-4000-8000-000000000812')
        + (select count(*) from public.notifications where id = '00000000-0000-4000-8000-000000000807')
    )::integer,
    0,
    'tenant cannot read soft-deleted rows'
);
select is(
    (select count(*)::integer from public.tenants where id = '00000000-0000-4000-8000-000000000205'),
    0,
    'tenant cannot read tenant row on a deleted property'
);

select set_config('request.jwt.claim.sub', '00000000-0000-4000-8000-000000000001', true);
select set_config('request.jwt.claims', '{"sub":"00000000-0000-4000-8000-000000000001","role":"authenticated","email":"owner-a@example.test"}', true);
select lives_ok(
    $$select public.record_payment(
        '00000000-0000-4000-8000-000000000701',
        '00000000-0000-4000-8000-000000000001',
        '00000000-0000-4000-8000-000000000201',
        '00000000-0000-4000-8000-000000000301',
        200.00,
        'cash',
        now(),
        '00000000-0000-4000-8000-000000000601'
    )$$,
    'payment posting is transactional'
);
select is(
    (select sum(a.amount) from public.payment_allocations a
     join public.payments p on p.id = a.payment_id
     where p.client_mutation_id = '00000000-0000-4000-8000-000000000601'),
    200.00::numeric,
    'payment allocation total is exact'
);
select is(
    (select outstanding from public.charge_balances where charge_id = '00000000-0000-4000-8000-000000000401'),
    300.00::numeric,
    'payment is allocated to oldest charge first'
);
select is(
    (select days_31_60 from public.tenant_aging where owner_id = '00000000-0000-4000-8000-000000000001'),
    300.00::numeric,
    'aging reports remaining 31-60 day balance'
);
select is(
    (select days_1_30 from public.tenant_aging where owner_id = '00000000-0000-4000-8000-000000000001'),
    600.00::numeric,
    'aging reports 1-30 day balance'
);
select is(
    (select current_amount from public.tenant_aging where owner_id = '00000000-0000-4000-8000-000000000001'),
    100.00::numeric,
    'aging reports not-yet-due balance'
);
select is(
    (select total_outstanding from public.tenant_aging where owner_id = '00000000-0000-4000-8000-000000000001'),
    1000.00::numeric,
    'statement aging total reconciles to open balances'
);
select throws_ok(
    $test$insert into public.properties (owner_id, name, address, client_mutation_id)
          values (
              '00000000-0000-4000-8000-000000000001',
              'Duplicate mutation',
              'Duplicate address',
              '00000000-0000-4000-8000-000000000501'
          )$test$,
    '23505',
    null,
    'duplicate client mutation is rejected idempotently'
);

select * from finish();
rollback;
