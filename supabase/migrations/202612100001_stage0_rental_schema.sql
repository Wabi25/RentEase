create schema if not exists extensions;
create extension if not exists pgcrypto with schema extensions;

create table public.profiles (
    id uuid primary key references auth.users (id) on delete cascade,
    email text,
    display_name text,
    created_at timestamptz not null default now(),
    updated_at timestamptz not null default now()
);

create table public.account_memberships (
    id uuid primary key default gen_random_uuid(),
    owner_id uuid not null references auth.users (id) on delete cascade,
    user_id uuid not null references auth.users (id) on delete cascade,
    role text not null check (role in ('owner', 'manager', 'accountant', 'tenant')),
    tenant_id uuid,
    property_id uuid,
    created_at timestamptz not null default now(),
    constraint account_memberships_role_scope_check check (
        (role = 'tenant' and tenant_id is not null and property_id is null)
        or (role = 'manager' and tenant_id is null and property_id is not null)
        or (role in ('owner', 'accountant') and tenant_id is null and property_id is null)
    )
);
create unique index account_memberships_staff_unique
    on public.account_memberships (owner_id, user_id, property_id)
    where role = 'manager';
create unique index account_memberships_owner_accountant_unique
    on public.account_memberships (owner_id, user_id)
    where role in ('owner', 'accountant');
create unique index account_memberships_tenant_unique
    on public.account_memberships (owner_id, user_id, tenant_id)
    where role = 'tenant';
create index account_memberships_user_idx
    on public.account_memberships (user_id, owner_id);

create table public.properties (
    id uuid primary key default gen_random_uuid(),
    owner_id uuid not null references auth.users (id) on delete restrict,
    name text not null check (length(btrim(name)) between 1 and 120),
    address text not null check (length(btrim(address)) between 1 and 500),
    timezone text not null default 'Asia/Manila',
    updated_at timestamptz not null default now(),
    deleted_at timestamptz,
    client_mutation_id uuid not null default gen_random_uuid(),
    unique (owner_id, id)
);

create table public.tenants (
    id uuid primary key default gen_random_uuid(),
    owner_id uuid not null references auth.users (id) on delete restrict,
    property_id uuid not null,
    name text not null check (length(btrim(name)) between 1 and 160),
    email text not null check (position('@' in email) > 1),
    phone text,
    updated_at timestamptz not null default now(),
    deleted_at timestamptz,
    client_mutation_id uuid not null default gen_random_uuid(),
    unique (owner_id, id),
    foreign key (owner_id, property_id) references public.properties (owner_id, id) on delete restrict
);
create index tenants_property_idx on public.tenants (owner_id, property_id) where deleted_at is null;
create index tenants_email_idx on public.tenants (owner_id, lower(email));

alter table public.account_memberships
    add constraint account_memberships_tenant_fk
    foreign key (owner_id, tenant_id) references public.tenants (owner_id, id) on delete cascade;
alter table public.account_memberships
    add constraint account_memberships_property_fk
    foreign key (owner_id, property_id) references public.properties (owner_id, id) on delete cascade;

create table public.leases (
    id uuid primary key default gen_random_uuid(),
    owner_id uuid not null references auth.users (id) on delete restrict,
    property_id uuid not null,
    tenant_id uuid not null,
    rent_amount numeric(12, 2) not null check (rent_amount > 0),
    starts_on date not null,
    ends_on date,
    due_day smallint not null check (due_day between 1 and 28),
    status text not null default 'active' check (status in ('draft', 'active', 'ended', 'terminated')),
    updated_at timestamptz not null default now(),
    deleted_at timestamptz,
    client_mutation_id uuid not null default gen_random_uuid(),
    unique (owner_id, id),
    unique (owner_id, id, tenant_id),
    foreign key (owner_id, property_id) references public.properties (owner_id, id) on delete restrict,
    foreign key (owner_id, tenant_id) references public.tenants (owner_id, id) on delete restrict,
    check (ends_on is null or ends_on >= starts_on)
);
create index leases_tenant_idx on public.leases (owner_id, tenant_id) where deleted_at is null;

create table public.charges (
    id uuid primary key default gen_random_uuid(),
    owner_id uuid not null references auth.users (id) on delete restrict,
    tenant_id uuid not null,
    lease_id uuid not null,
    description text not null check (length(btrim(description)) between 1 and 240),
    amount numeric(12, 2) not null check (amount > 0),
    due_date date not null,
    status text not null default 'open' check (status in ('open', 'void')),
    updated_at timestamptz not null default now(),
    deleted_at timestamptz,
    client_mutation_id uuid not null default gen_random_uuid(),
    unique (owner_id, id),
    unique (owner_id, id, tenant_id),
    foreign key (owner_id, tenant_id) references public.tenants (owner_id, id) on delete restrict,
    foreign key (owner_id, lease_id, tenant_id) references public.leases (owner_id, id, tenant_id) on delete restrict
);
create index charges_owner_due_idx on public.charges (owner_id, due_date, id) where deleted_at is null and status = 'open';
create index charges_tenant_due_idx on public.charges (owner_id, tenant_id, due_date) where deleted_at is null and status = 'open';

create table public.invoices (
    id uuid primary key default gen_random_uuid(),
    owner_id uuid not null references auth.users (id) on delete restrict,
    tenant_id uuid not null,
    lease_id uuid not null,
    invoice_number text not null check (length(btrim(invoice_number)) between 1 and 64),
    amount_due numeric(12, 2) not null check (amount_due >= 0),
    due_date date not null,
    status text not null default 'issued' check (status in ('draft', 'issued', 'paid', 'void')),
    updated_at timestamptz not null default now(),
    deleted_at timestamptz,
    client_mutation_id uuid not null default gen_random_uuid(),
    unique (owner_id, id),
    unique (owner_id, invoice_number),
    unique (owner_id, id, tenant_id),
    foreign key (owner_id, tenant_id) references public.tenants (owner_id, id) on delete restrict,
    foreign key (owner_id, lease_id, tenant_id) references public.leases (owner_id, id, tenant_id) on delete restrict
);
create index invoices_tenant_due_idx on public.invoices (owner_id, tenant_id, due_date) where deleted_at is null;

create table public.payments (
    id uuid primary key default gen_random_uuid(),
    owner_id uuid not null references auth.users (id) on delete restrict,
    tenant_id uuid not null,
    lease_id uuid not null,
    amount numeric(12, 2) not null check (amount > 0),
    method text not null check (method in ('cash', 'bank_transfer', 'e_wallet', 'check', 'other')),
    paid_at timestamptz not null default now(),
    reference text,
    updated_at timestamptz not null default now(),
    deleted_at timestamptz,
    client_mutation_id uuid not null default gen_random_uuid(),
    unique (owner_id, id),
    unique (owner_id, id, tenant_id),
    foreign key (owner_id, tenant_id) references public.tenants (owner_id, id) on delete restrict,
    foreign key (owner_id, lease_id, tenant_id) references public.leases (owner_id, id, tenant_id) on delete restrict
);
create index payments_tenant_paid_idx on public.payments (owner_id, tenant_id, paid_at desc) where deleted_at is null;

create table public.payment_allocations (
    id uuid primary key default gen_random_uuid(),
    owner_id uuid not null references auth.users (id) on delete restrict,
    tenant_id uuid not null,
    payment_id uuid not null,
    charge_id uuid not null,
    amount numeric(12, 2) not null check (amount > 0),
    updated_at timestamptz not null default now(),
    deleted_at timestamptz,
    client_mutation_id uuid not null default gen_random_uuid(),
    unique (owner_id, id),
    unique (payment_id, charge_id),
    foreign key (owner_id, payment_id, tenant_id) references public.payments (owner_id, id, tenant_id) on delete restrict,
    foreign key (owner_id, charge_id, tenant_id) references public.charges (owner_id, id, tenant_id) on delete restrict
);
create index payment_allocations_charge_idx on public.payment_allocations (owner_id, charge_id) where deleted_at is null;

create table public.proofs (
    id uuid primary key default gen_random_uuid(),
    owner_id uuid not null references auth.users (id) on delete restrict,
    tenant_id uuid not null,
    payment_id uuid,
    object_path text not null unique,
    mime_type text not null check (mime_type in ('image/jpeg', 'image/png', 'application/pdf')),
    size_bytes bigint not null check (size_bytes between 1 and 10485760),
    submitted_by uuid not null default auth.uid() references auth.users (id) on delete restrict,
    status text not null default 'pending' check (status in ('pending', 'accepted', 'rejected')),
    updated_at timestamptz not null default now(),
    deleted_at timestamptz,
    client_mutation_id uuid not null default gen_random_uuid(),
    unique (owner_id, id),
    foreign key (owner_id, tenant_id) references public.tenants (owner_id, id) on delete restrict,
    foreign key (owner_id, payment_id, tenant_id) references public.payments (owner_id, id, tenant_id) on delete restrict
);
create index proofs_tenant_created_idx on public.proofs (owner_id, tenant_id, updated_at desc) where deleted_at is null;

create table public.reports (
    id uuid primary key default gen_random_uuid(),
    owner_id uuid not null references auth.users (id) on delete restrict,
    report_type text not null check (report_type in ('statement_of_account', 'aging', 'collection_summary')),
    period_start date not null,
    period_end date not null,
    payload jsonb not null default '{}'::jsonb,
    updated_at timestamptz not null default now(),
    deleted_at timestamptz,
    client_mutation_id uuid not null default gen_random_uuid(),
    unique (owner_id, id),
    check (period_end >= period_start)
);
create index reports_owner_period_idx on public.reports (owner_id, period_start, period_end) where deleted_at is null;

create table public.notifications (
    id uuid primary key default gen_random_uuid(),
    owner_id uuid not null references auth.users (id) on delete restrict,
    recipient_user_id uuid references auth.users (id) on delete set null,
    tenant_id uuid,
    kind text not null check (kind in ('charge_due', 'payment_received', 'proof_reviewed', 'general')),
    payload jsonb not null default '{}'::jsonb,
    read_at timestamptz,
    updated_at timestamptz not null default now(),
    deleted_at timestamptz,
    client_mutation_id uuid not null default gen_random_uuid(),
    unique (owner_id, id),
    foreign key (owner_id, tenant_id) references public.tenants (owner_id, id) on delete restrict,
    check (recipient_user_id is not null or tenant_id is not null)
);
create index notifications_recipient_idx on public.notifications (recipient_user_id, updated_at desc) where deleted_at is null;

create table public.tenant_invites (
    id uuid primary key default gen_random_uuid(),
    owner_id uuid not null references auth.users (id) on delete cascade,
    tenant_id uuid not null,
    invited_email text not null check (position('@' in invited_email) > 1),
    token_hash text not null unique,
    expires_at timestamptz not null,
    accepted_at timestamptz,
    revoked_at timestamptz,
    created_at timestamptz not null default now(),
    foreign key (owner_id, tenant_id) references public.tenants (owner_id, id) on delete cascade
);
create index tenant_invites_owner_idx on public.tenant_invites (owner_id, created_at desc);

create table public.client_mutations (
    owner_id uuid not null references auth.users (id) on delete cascade,
    client_mutation_id uuid not null,
    table_name text not null,
    record_id uuid not null,
    applied_at timestamptz not null default now(),
    primary key (owner_id, client_mutation_id)
);

create or replace function public.can_read_owner(p_owner_id uuid)
returns boolean
language sql
stable
security definer
set search_path = ''
as $$
    select auth.uid() = p_owner_id
        or exists (
            select 1
            from public.account_memberships m
            where m.owner_id = p_owner_id
              and m.user_id = auth.uid()
              and m.role in ('owner', 'accountant')
        );
$$;

create or replace function public.can_read_property(p_owner_id uuid, p_property_id uuid)
returns boolean
language sql
stable
security definer
set search_path = ''
as $$
    select public.can_read_owner(p_owner_id)
        or exists (
            select 1
            from public.account_memberships m
            where m.owner_id = p_owner_id
              and m.user_id = auth.uid()
              and m.role = 'manager'
              and m.property_id = p_property_id
        );
$$;

create or replace function public.can_write_owner(p_owner_id uuid)
returns boolean
language sql
stable
security definer
set search_path = ''
as $$
    select auth.uid() = p_owner_id
        or exists (
            select 1
            from public.account_memberships m
            where m.owner_id = p_owner_id
              and m.user_id = auth.uid()
              and m.role in ('owner', 'manager')
        );
$$;

create or replace function public.is_tenant_for(p_owner_id uuid, p_tenant_id uuid)
returns boolean
language sql
stable
security definer
set search_path = ''
as $$
    select exists (
        select 1
        from public.account_memberships m
        where m.owner_id = p_owner_id
          and m.user_id = auth.uid()
          and m.tenant_id = p_tenant_id
          and m.role = 'tenant'
    );
$$;

create or replace function public.is_tenant_on_property(p_owner_id uuid, p_property_id uuid)
returns boolean
language sql
stable
security definer
set search_path = ''
as $$
    select exists (
        select 1
        from public.tenants t
        join public.account_memberships m
          on m.owner_id = t.owner_id
         and m.tenant_id = t.id
         and m.user_id = auth.uid()
         and m.role = 'tenant'
        where t.owner_id = p_owner_id
          and t.property_id = p_property_id
          and t.deleted_at is null
          and exists (
              select 1 from public.properties p
              where p.owner_id = t.owner_id
                and p.id = t.property_id
                and p.deleted_at is null
          )
    );
$$;

create or replace function public.is_account_owner(p_owner_id uuid)
returns boolean
language sql
stable
security definer
set search_path = ''
as $$
    select auth.uid() = p_owner_id
        or exists (
            select 1
            from public.account_memberships m
            where m.owner_id = p_owner_id
              and m.user_id = auth.uid()
              and m.role = 'owner'
        );
$$;

create or replace function public.handle_new_auth_user()
returns trigger
language plpgsql
security definer
set search_path = ''
as $$
begin
    insert into public.profiles (id, email, display_name)
    values (new.id, new.email, coalesce(new.raw_user_meta_data ->> 'full_name', new.raw_user_meta_data ->> 'name'))
    on conflict (id) do update set email = excluded.email;

    insert into public.account_memberships (owner_id, user_id, role)
    values (new.id, new.id, 'owner')
    on conflict (owner_id, user_id) where role in ('owner', 'accountant') do nothing;
    return new;
end;
$$;

create trigger on_auth_user_created
    after insert on auth.users
    for each row execute function public.handle_new_auth_user();

create or replace function public.track_client_mutation()
returns trigger
language plpgsql
security definer
set search_path = ''
as $$
begin
    if tg_op = 'UPDATE' and (new.id <> old.id or new.owner_id <> old.owner_id) then
        raise exception 'record id and owner scope are immutable' using errcode = '23514';
    end if;
    if new.client_mutation_id is null then
        raise exception 'client_mutation_id is required' using errcode = '23502';
    end if;
    if tg_op = 'UPDATE' and new.client_mutation_id = old.client_mutation_id then
        raise exception 'client_mutation_id must change for each update' using errcode = '23514';
    end if;

    insert into public.client_mutations (owner_id, client_mutation_id, table_name, record_id)
    values (new.owner_id, new.client_mutation_id, tg_table_name, new.id)
    on conflict (owner_id, client_mutation_id) do nothing;
    if not found then
        raise exception 'client mutation was already applied' using errcode = '23505';
    end if;

    new.updated_at := clock_timestamp();
    if tg_op = 'UPDATE' and new.updated_at <= old.updated_at then
        new.updated_at := old.updated_at + interval '1 microsecond';
    end if;
    return new;
end;
$$;

create trigger properties_track_mutation before insert or update on public.properties
    for each row execute function public.track_client_mutation();
create trigger tenants_track_mutation before insert or update on public.tenants
    for each row execute function public.track_client_mutation();
create trigger leases_track_mutation before insert or update on public.leases
    for each row execute function public.track_client_mutation();
create trigger charges_track_mutation before insert or update on public.charges
    for each row execute function public.track_client_mutation();
create trigger invoices_track_mutation before insert or update on public.invoices
    for each row execute function public.track_client_mutation();
create trigger payments_track_mutation before insert or update on public.payments
    for each row execute function public.track_client_mutation();
create trigger payment_allocations_track_mutation before insert or update on public.payment_allocations
    for each row execute function public.track_client_mutation();
create trigger proofs_track_mutation before insert or update on public.proofs
    for each row execute function public.track_client_mutation();
create trigger reports_track_mutation before insert or update on public.reports
    for each row execute function public.track_client_mutation();
create trigger notifications_track_mutation before insert or update on public.notifications
    for each row execute function public.track_client_mutation();

create or replace function public.accept_tenant_invite(p_token text)
returns uuid
language plpgsql
security definer
set search_path = ''
as $$
declare
    invite public.tenant_invites%rowtype;
    jwt_email text;
begin
    if auth.uid() is null or p_token is null or length(p_token) < 32 then
        raise exception 'valid authenticated invite token required' using errcode = '42501';
    end if;
    jwt_email := lower(coalesce(auth.jwt() ->> 'email', ''));

    select i.* into invite
    from public.tenant_invites i
    where i.token_hash = pg_catalog.encode(
        extensions.digest(pg_catalog.convert_to(p_token, 'UTF8'), 'sha256'),
        'hex'
    )
      and i.expires_at > now()
      and i.accepted_at is null
      and i.revoked_at is null
      and lower(i.invited_email) = jwt_email
    for update;

    if not found then
        raise exception 'invite is invalid, expired, used, or belongs to another email' using errcode = '42501';
    end if;

    update public.tenant_invites set accepted_at = now() where id = invite.id;
    insert into public.account_memberships (owner_id, user_id, role, tenant_id)
    values (invite.owner_id, auth.uid(), 'tenant', invite.tenant_id)
    on conflict (owner_id, user_id, tenant_id) where role = 'tenant' do nothing;
    return invite.tenant_id;
end;
$$;

create or replace function public.record_payment(
    p_payment_id uuid,
    p_owner_id uuid,
    p_tenant_id uuid,
    p_lease_id uuid,
    p_amount numeric,
    p_method text,
    p_paid_at timestamptz,
    p_client_mutation_id uuid
)
returns jsonb
language plpgsql
security definer
set search_path = ''
as $$
declare
    new_payment_id uuid;
    payment_updated_at timestamptz;
    remaining numeric(12, 2);
    outstanding numeric(12, 2);
    allocation_amount numeric(12, 2);
    charge_row record;
    applied numeric(12, 2) := 0;
begin
    if auth.uid() is null or not public.can_write_owner(p_owner_id) then
        raise exception 'not authorized to record payment' using errcode = '42501';
    end if;
    if p_amount is null or p_amount <= 0 or p_amount <> round(p_amount, 2) then
        raise exception 'payment amount must be positive with at most two decimal places' using errcode = '22023';
    end if;
    if p_payment_id is null or p_client_mutation_id is null or p_paid_at is null then
        raise exception 'payment id, timestamp, and client mutation id are required' using errcode = '22023';
    end if;
    if not exists (
        select 1 from public.leases l
        where l.owner_id = p_owner_id and l.id = p_lease_id
          and l.tenant_id = p_tenant_id and l.deleted_at is null
    ) then
        raise exception 'lease does not belong to tenant and owner' using errcode = '23503';
    end if;

    insert into public.payments (id, owner_id, tenant_id, lease_id, amount, method, paid_at, client_mutation_id)
    values (p_payment_id, p_owner_id, p_tenant_id, p_lease_id, p_amount, p_method, p_paid_at, p_client_mutation_id)
    returning id, updated_at into new_payment_id, payment_updated_at;

    remaining := p_amount;
    for charge_row in
        select c.id, c.amount
        from public.charges c
        where c.owner_id = p_owner_id
          and c.tenant_id = p_tenant_id
          and c.lease_id = p_lease_id
          and c.status = 'open'
          and c.deleted_at is null
        order by c.due_date asc, c.id asc
        for update
    loop
        exit when remaining = 0;
        select greatest(charge_row.amount - coalesce(sum(a.amount), 0), 0)
        into outstanding
        from public.payment_allocations a
        where a.owner_id = p_owner_id
          and a.charge_id = charge_row.id
          and a.deleted_at is null;
        allocation_amount := least(remaining, outstanding);
        if allocation_amount > 0 then
            insert into public.payment_allocations (owner_id, tenant_id, payment_id, charge_id, amount)
            values (p_owner_id, p_tenant_id, new_payment_id, charge_row.id, allocation_amount);
            remaining := remaining - allocation_amount;
            applied := applied + allocation_amount;
        end if;
    end loop;

    return pg_catalog.jsonb_build_object(
        'payment', pg_catalog.jsonb_build_object(
            'id', new_payment_id,
            'owner_id', p_owner_id,
            'tenant_id', p_tenant_id,
            'lease_id', p_lease_id,
            'amount', p_amount,
            'method', p_method,
            'paid_at', p_paid_at,
            'updated_at', payment_updated_at,
            'deleted_at', null,
            'client_mutation_id', p_client_mutation_id
        ),
        'allocated', applied,
        'unapplied', remaining
    );
end;
$$;

create view public.charge_balances
with (security_invoker = true)
as
select
    c.owner_id,
    c.id as charge_id,
    c.tenant_id,
    c.lease_id,
    c.description,
    c.amount,
    c.due_date,
    c.status,
    greatest(c.amount - coalesce(sum(a.amount) filter (where a.deleted_at is null), 0), 0)::numeric(12, 2) as outstanding
from public.charges c
left join public.payment_allocations a
    on a.owner_id = c.owner_id and a.charge_id = c.id
where c.deleted_at is null
group by c.owner_id, c.id;

create view public.tenant_aging
with (security_invoker = true)
as
select
    owner_id,
    tenant_id,
    sum(outstanding)::numeric(12, 2) as total_outstanding,
    (sum(outstanding) filter (where due_date >= current_date))::numeric(12, 2) as current_amount,
    (sum(outstanding) filter (where due_date < current_date and due_date >= current_date - 30))::numeric(12, 2) as days_1_30,
    (sum(outstanding) filter (where due_date < current_date - 30 and due_date >= current_date - 60))::numeric(12, 2) as days_31_60,
    (sum(outstanding) filter (where due_date < current_date - 60 and due_date >= current_date - 90))::numeric(12, 2) as days_61_90,
    (sum(outstanding) filter (where due_date < current_date - 90))::numeric(12, 2) as over_90
from public.charge_balances
where status = 'open' and outstanding > 0
group by owner_id, tenant_id;

alter table public.profiles enable row level security;
alter table public.account_memberships enable row level security;
alter table public.properties enable row level security;
alter table public.tenants enable row level security;
alter table public.leases enable row level security;
alter table public.charges enable row level security;
alter table public.invoices enable row level security;
alter table public.payments enable row level security;
alter table public.payment_allocations enable row level security;
alter table public.proofs enable row level security;
alter table public.reports enable row level security;
alter table public.notifications enable row level security;
alter table public.tenant_invites enable row level security;
alter table public.client_mutations enable row level security;

create policy "profiles_select_self" on public.profiles
    for select to authenticated using (id = (select auth.uid()));
create policy "profiles_update_self" on public.profiles
    for update to authenticated using (id = (select auth.uid()))
    with check (id = (select auth.uid()));

create policy "memberships_select_related" on public.account_memberships
    for select to authenticated using (
        user_id = (select auth.uid()) or public.can_read_owner(owner_id)
    );
create policy "memberships_owner_insert" on public.account_memberships
    for insert to authenticated with check (public.is_account_owner(owner_id));
create policy "memberships_owner_update" on public.account_memberships
    for update to authenticated using (public.is_account_owner(owner_id))
    with check (public.is_account_owner(owner_id));
create policy "memberships_owner_delete" on public.account_memberships
    for delete to authenticated using (public.is_account_owner(owner_id));

create policy "properties_owner_read" on public.properties
    for select to authenticated using (
        public.can_read_property(owner_id, id) or public.is_tenant_on_property(owner_id, id)
    );
create policy "properties_owner_insert" on public.properties
    for insert to authenticated with check (public.can_write_owner(owner_id));
create policy "properties_owner_update" on public.properties
    for update to authenticated using (public.can_write_owner(owner_id))
    with check (public.can_write_owner(owner_id));

create policy "tenants_owner_read" on public.tenants
    for select to authenticated using (
        public.can_read_property(owner_id, property_id)
        or (
            deleted_at is null
            and public.is_tenant_for(owner_id, id)
            and public.is_tenant_on_property(owner_id, property_id)
        )
    );
create policy "tenants_owner_insert" on public.tenants
    for insert to authenticated with check (public.can_write_owner(owner_id));
create policy "tenants_owner_update" on public.tenants
    for update to authenticated using (public.can_write_owner(owner_id))
    with check (public.can_write_owner(owner_id));

create policy "leases_related_read" on public.leases
    for select to authenticated using (
        public.can_read_property(owner_id, property_id)
        or (deleted_at is null and public.is_tenant_for(owner_id, tenant_id))
    );
create policy "leases_owner_insert" on public.leases
    for insert to authenticated with check (public.can_write_owner(owner_id));
create policy "leases_owner_update" on public.leases
    for update to authenticated using (public.can_write_owner(owner_id))
    with check (public.can_write_owner(owner_id));

create policy "charges_related_read" on public.charges
    for select to authenticated using (
        public.can_read_owner(owner_id)
        or exists (
            select 1 from public.leases l
            where l.owner_id = charges.owner_id
              and l.id = charges.lease_id
              and public.can_read_property(l.owner_id, l.property_id)
        )
        or (deleted_at is null and public.is_tenant_for(owner_id, tenant_id))
    );
create policy "charges_owner_insert" on public.charges
    for insert to authenticated with check (public.can_write_owner(owner_id));
create policy "charges_owner_update" on public.charges
    for update to authenticated using (public.can_write_owner(owner_id))
    with check (public.can_write_owner(owner_id));

create policy "invoices_related_read" on public.invoices
    for select to authenticated using (
        public.can_read_owner(owner_id)
        or exists (
            select 1 from public.leases l
            where l.owner_id = invoices.owner_id
              and l.id = invoices.lease_id
              and public.can_read_property(l.owner_id, l.property_id)
        )
        or (deleted_at is null and public.is_tenant_for(owner_id, tenant_id))
    );
create policy "invoices_owner_insert" on public.invoices
    for insert to authenticated with check (public.can_write_owner(owner_id));
create policy "invoices_owner_update" on public.invoices
    for update to authenticated using (public.can_write_owner(owner_id))
    with check (public.can_write_owner(owner_id));

create policy "payments_related_read" on public.payments
    for select to authenticated using (
        public.can_read_owner(owner_id)
        or exists (
            select 1 from public.leases l
            where l.owner_id = payments.owner_id
              and l.id = payments.lease_id
              and public.can_read_property(l.owner_id, l.property_id)
        )
        or (deleted_at is null and public.is_tenant_for(owner_id, tenant_id))
    );

create policy "allocations_related_read" on public.payment_allocations
    for select to authenticated using (
        public.can_read_owner(owner_id)
        or exists (
            select 1 from public.payments p
            where p.owner_id = payment_allocations.owner_id
              and p.id = payment_allocations.payment_id
              and (
                  public.is_tenant_for(p.owner_id, p.tenant_id)
                  or exists (
                      select 1 from public.leases l
                      where l.owner_id = p.owner_id
                        and l.id = p.lease_id
                        and public.can_read_property(l.owner_id, l.property_id)
                  )
              )
        )
        and (deleted_at is null or public.can_read_owner(owner_id))
    );

create policy "proofs_related_read" on public.proofs
    for select to authenticated using (
        public.can_read_owner(owner_id)
        or exists (
            select 1 from public.tenants t
            where t.owner_id = proofs.owner_id
              and t.id = proofs.tenant_id
              and public.can_read_property(t.owner_id, t.property_id)
        )
        or (deleted_at is null and public.is_tenant_for(owner_id, tenant_id))
    );
create policy "proofs_tenant_insert_own_pending" on public.proofs
    for insert to authenticated with check (
        submitted_by = (select auth.uid())
        and status = 'pending'
        and public.is_tenant_for(owner_id, tenant_id)
    );
create policy "proofs_owner_update" on public.proofs
    for update to authenticated using (public.can_write_owner(owner_id))
    with check (public.can_write_owner(owner_id));

create policy "reports_owner_read" on public.reports
    for select to authenticated using (public.can_read_owner(owner_id));
create policy "reports_owner_insert" on public.reports
    for insert to authenticated with check (public.can_write_owner(owner_id));
create policy "reports_owner_update" on public.reports
    for update to authenticated using (public.can_write_owner(owner_id))
    with check (public.can_write_owner(owner_id));

create policy "notifications_related_read" on public.notifications
    for select to authenticated using (
        public.can_read_owner(owner_id)
        or (
            deleted_at is null
            and (
                recipient_user_id = (select auth.uid())
                or (tenant_id is not null and public.is_tenant_for(owner_id, tenant_id))
                or exists (
                    select 1 from public.tenants t
                    where t.owner_id = notifications.owner_id
                      and t.id = notifications.tenant_id
                      and public.can_read_property(t.owner_id, t.property_id)
                )
            )
        )
    );
create policy "notifications_owner_insert" on public.notifications
    for insert to authenticated with check (
        public.can_write_owner(owner_id)
        and (
            recipient_user_id is null
            or recipient_user_id = (select auth.uid())
            or exists (
                select 1
                from public.account_memberships m
                where m.owner_id = notifications.owner_id
                  and m.user_id = notifications.recipient_user_id
                  and (
                      (notifications.tenant_id is not null and m.role = 'tenant' and m.tenant_id = notifications.tenant_id)
                      or (notifications.tenant_id is null and m.role in ('owner', 'manager', 'accountant'))
                  )
            )
        )
    );

create policy "invites_owner_read" on public.tenant_invites
    for select to authenticated using (public.is_account_owner(owner_id));
create policy "invites_owner_insert" on public.tenant_invites
    for insert to authenticated with check (public.can_write_owner(owner_id));
create policy "invites_owner_update" on public.tenant_invites
    for update to authenticated using (public.can_write_owner(owner_id))
    with check (public.can_write_owner(owner_id));
create policy "invites_owner_delete" on public.tenant_invites
    for delete to authenticated using (public.is_account_owner(owner_id));

grant select on public.profiles to authenticated;
grant update (display_name) on public.profiles to authenticated;
grant select, insert, update, delete on public.account_memberships to authenticated;
grant select, insert, update, delete on
    public.properties, public.tenants, public.leases, public.charges, public.invoices,
    public.proofs, public.reports, public.tenant_invites
to authenticated;
grant select, insert on public.notifications to authenticated;
grant select on public.payments, public.payment_allocations to authenticated;
grant select on public.charge_balances, public.tenant_aging to authenticated;
revoke all on public.profiles, public.account_memberships, public.properties, public.tenants,
    public.leases, public.charges, public.invoices, public.payments,
    public.payment_allocations, public.proofs, public.reports, public.notifications,
    public.tenant_invites, public.client_mutations, public.charge_balances, public.tenant_aging
from public, anon;
revoke all on public.client_mutations from authenticated;

revoke all on function public.can_read_owner(uuid) from public, anon;
revoke all on function public.can_read_property(uuid, uuid) from public, anon;
revoke all on function public.can_write_owner(uuid) from public, anon;
revoke all on function public.is_tenant_for(uuid, uuid) from public, anon;
revoke all on function public.is_tenant_on_property(uuid, uuid) from public, anon;
revoke all on function public.is_account_owner(uuid) from public, anon;
revoke all on function public.handle_new_auth_user() from public, anon, authenticated;
revoke all on function public.track_client_mutation() from public, anon, authenticated;
grant execute on function public.can_read_owner(uuid) to authenticated;
grant execute on function public.can_read_property(uuid, uuid) to authenticated;
grant execute on function public.can_write_owner(uuid) to authenticated;
grant execute on function public.is_tenant_for(uuid, uuid) to authenticated;
grant execute on function public.is_tenant_on_property(uuid, uuid) to authenticated;
grant execute on function public.is_account_owner(uuid) to authenticated;
revoke all on function public.accept_tenant_invite(text) from public, anon;
grant execute on function public.accept_tenant_invite(text) to authenticated;
revoke all on function public.record_payment(uuid, uuid, uuid, uuid, numeric, text, timestamptz, uuid) from public, anon;
grant execute on function public.record_payment(uuid, uuid, uuid, uuid, numeric, text, timestamptz, uuid) to authenticated;

insert into storage.buckets (id, name, public, file_size_limit, allowed_mime_types)
values (
    'rental-proofs',
    'rental-proofs',
    false,
    10485760,
    array['image/jpeg', 'image/png', 'application/pdf']
)
on conflict (id) do update
set public = false,
    file_size_limit = excluded.file_size_limit,
    allowed_mime_types = excluded.allowed_mime_types;

create policy "proof_objects_insert_submitted_by_tenant" on storage.objects
    for insert to authenticated with check (
        bucket_id = 'rental-proofs'
        and exists (
            select 1 from public.proofs p
            where p.object_path = storage.objects.name
              and p.owner_id::text = split_part(storage.objects.name, '/', 1)
              and p.tenant_id::text = split_part(storage.objects.name, '/', 2)
              and p.submitted_by = (select auth.uid())
              and p.status = 'pending'
              and p.deleted_at is null
        )
    );
create policy "proof_objects_read_related" on storage.objects
    for select to authenticated using (
        bucket_id = 'rental-proofs'
        and exists (
            select 1
            from public.proofs p
            join public.tenants t
              on t.owner_id = p.owner_id
             and t.id = p.tenant_id
            where p.object_path = storage.objects.name
              and (
                  public.can_read_property(p.owner_id, t.property_id)
                  or (
                      p.deleted_at is null
                      and t.deleted_at is null
                      and public.is_tenant_for(p.owner_id, p.tenant_id)
                  )
              )
              and p.deleted_at is null
        )
    );
create policy "proof_objects_delete_owner" on storage.objects
    for delete to authenticated using (
        bucket_id = 'rental-proofs'
        and exists (
            select 1 from public.proofs p
            where p.object_path = storage.objects.name
              and public.is_account_owner(p.owner_id)
        )
    );

grant usage on schema public to authenticated;
