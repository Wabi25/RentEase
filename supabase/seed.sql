-- Local-only demo records. Supabase CLI applies this file during local db reset only.
insert into auth.users (
    id,
    aud,
    role,
    email,
    encrypted_password,
    email_confirmed_at,
    created_at,
    updated_at,
    raw_app_meta_data,
    raw_user_meta_data
)
values (
    '10000000-0000-4000-8000-000000000001',
    'authenticated',
    'authenticated',
    'owner@demo.rentease.local',
    '',
    now(),
    now(),
    now(),
    '{"provider":"email","providers":["email"]}'::jsonb,
    '{"full_name":"Demo Owner"}'::jsonb
)
on conflict (id) do nothing;

insert into public.properties (id, owner_id, name, address, client_mutation_id)
values (
    '10000000-0000-4000-8000-000000000101',
    '10000000-0000-4000-8000-000000000001',
    'Demo Property',
    'Local demo address, Philippines',
    '10000000-0000-4000-8000-000000000201'
)
on conflict (id) do nothing;

insert into public.tenants (id, owner_id, property_id, name, email, client_mutation_id)
values (
    '10000000-0000-4000-8000-000000000102',
    '10000000-0000-4000-8000-000000000001',
    '10000000-0000-4000-8000-000000000101',
    'Demo Tenant',
    'tenant@demo.rentease.local',
    '10000000-0000-4000-8000-000000000202'
)
on conflict (id) do nothing;

insert into public.leases (
    id, owner_id, property_id, tenant_id, rent_amount, starts_on, due_day, client_mutation_id
)
values (
    '10000000-0000-4000-8000-000000000103',
    '10000000-0000-4000-8000-000000000001',
    '10000000-0000-4000-8000-000000000101',
    '10000000-0000-4000-8000-000000000102',
    12500.00,
    date_trunc('month', current_date)::date,
    5,
    '10000000-0000-4000-8000-000000000203'
)
on conflict (id) do nothing;

insert into public.charges (
    id, owner_id, tenant_id, lease_id, description, amount, due_date, client_mutation_id
)
values (
    '10000000-0000-4000-8000-000000000104',
    '10000000-0000-4000-8000-000000000001',
    '10000000-0000-4000-8000-000000000102',
    '10000000-0000-4000-8000-000000000103',
    'Local demo rent charge',
    12500.00,
    current_date + 5,
    '10000000-0000-4000-8000-000000000204'
)
on conflict (id) do nothing;
