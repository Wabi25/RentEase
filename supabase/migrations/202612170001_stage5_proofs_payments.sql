create table public.units (
    id uuid primary key default gen_random_uuid(),
    owner_id uuid not null references auth.users (id) on delete restrict,
    property_id uuid not null,
    name text not null check (length(btrim(name)) between 1 and 80),
    created_at timestamptz not null default now(),
    unique (owner_id, id),
    unique (owner_id, property_id, id),
    unique (owner_id, property_id, name),
    foreign key (owner_id, property_id) references public.properties (owner_id, id) on delete restrict
);

create table public.tenant_payment_details (
    owner_id uuid not null references auth.users (id) on delete restrict,
    property_id uuid not null,
    qr_text text not null default '' check (length(qr_text) <= 1024),
    instructions text not null default '' check (length(instructions) <= 1200),
    updated_at timestamptz not null default now(),
    primary key (owner_id, property_id),
    foreign key (owner_id, property_id) references public.properties (owner_id, id) on delete cascade
);

alter table public.properties
    add column if not exists grace_days smallint not null default 0 check (grace_days between 0 and 90),
    add column if not exists late_fee_type text not null default 'none'
        check (late_fee_type in ('none', 'fixed', 'percentage')),
    add column if not exists late_fee_value numeric(12, 2) not null default 0 check (late_fee_value >= 0);

alter table public.leases
    add column if not exists unit_id uuid,
    add column if not exists deposit_amount numeric(12, 2) not null default 0 check (deposit_amount >= 0);

alter table public.leases
    add constraint leases_unit_fk
        foreign key (owner_id, property_id, unit_id)
        references public.units (owner_id, property_id, id) on delete restrict;

alter table public.proofs
    add column if not exists amount numeric(12, 2) not null default 0 check (amount >= 0),
    add column if not exists method text not null default 'other',
    add column if not exists reference text,
    add column if not exists paid_at timestamptz,
    add column if not exists note text not null default '',
    add column if not exists rejection_reason text,
    add column if not exists charge_ids uuid[] not null default '{}',
    add column if not exists revision_number integer not null default 1 check (revision_number > 0),
    add column if not exists supersedes_proof_id uuid references public.proofs (id) on delete set null;

alter table public.payments
    add column if not exists status text not null default 'posted'
        check (status in ('posted', 'void')),
    add column if not exists void_reason text;

create index proofs_reference_lookup_idx
    on public.proofs (owner_id, lower(btrim(reference)))
    where reference is not null and length(btrim(reference)) > 0 and deleted_at is null;

create table public.property_access_codes (
    id uuid primary key default gen_random_uuid(),
    owner_id uuid not null references auth.users (id) on delete cascade,
    property_id uuid not null,
    code_hash text not null unique,
    created_by uuid not null references auth.users (id) on delete restrict,
    created_at timestamptz not null default now(),
    revoked_at timestamptz,
    foreign key (owner_id, property_id) references public.properties (owner_id, id) on delete cascade
);
create index property_access_codes_active_idx
    on public.property_access_codes (owner_id, property_id)
    where revoked_at is null;

create table public.tenant_access_requests (
    id uuid primary key default gen_random_uuid(),
    owner_id uuid not null references auth.users (id) on delete restrict,
    property_id uuid not null,
    user_id uuid not null references auth.users (id) on delete cascade,
    email text not null,
    name text not null,
    phone text not null default '',
    unit_requested text not null default '',
    status text not null default 'pending' check (status in ('pending', 'approved', 'declined')),
    rejection_reason text,
    tenant_id uuid,
    lease_id uuid,
    created_at timestamptz not null default now(),
    updated_at timestamptz not null default now(),
    foreign key (owner_id, property_id) references public.properties (owner_id, id) on delete restrict,
    foreign key (owner_id, tenant_id) references public.tenants (owner_id, id) on delete restrict,
    foreign key (owner_id, lease_id) references public.leases (owner_id, id) on delete restrict
);
create unique index tenant_access_requests_pending_user_idx
    on public.tenant_access_requests (property_id, user_id)
    where status = 'pending';
create index tenant_access_requests_property_status_idx
    on public.tenant_access_requests (owner_id, property_id, status, created_at desc);

create table public.proof_files (
    id uuid primary key default gen_random_uuid(),
    owner_id uuid not null references auth.users (id) on delete restrict,
    tenant_id uuid not null,
    proof_id uuid not null,
    object_path text not null unique,
    name text not null,
    mime_type text not null check (mime_type in ('image/jpeg', 'image/png', 'application/pdf')),
    size_bytes bigint not null check (size_bytes between 1 and 2097152),
    sha256 text not null check (sha256 ~ '^[0-9a-f]{64}$'),
    created_at timestamptz not null default now(),
    foreign key (owner_id, tenant_id) references public.tenants (owner_id, id) on delete restrict,
    foreign key (owner_id, proof_id) references public.proofs (owner_id, id) on delete cascade
);
create index proof_files_hash_idx on public.proof_files (owner_id, sha256);

create table public.audit_logs (
    id uuid primary key default gen_random_uuid(),
    owner_id uuid not null references auth.users (id) on delete restrict,
    property_id uuid references public.properties (id) on delete restrict,
    actor_id uuid not null references auth.users (id) on delete restrict,
    event_type text not null,
    target_id uuid,
    details jsonb not null default '{}'::jsonb,
    created_at timestamptz not null default now()
);
create index audit_logs_property_created_idx on public.audit_logs (owner_id, property_id, created_at desc);

create table public.api_idempotency (
    actor_id uuid not null references auth.users (id) on delete cascade,
    client_request_id uuid not null,
    response jsonb,
    created_at timestamptz not null default now(),
    primary key (actor_id, client_request_id)
);

alter table public.units enable row level security;
alter table public.property_access_codes enable row level security;
alter table public.tenant_access_requests enable row level security;
alter table public.proof_files enable row level security;
alter table public.audit_logs enable row level security;
alter table public.api_idempotency enable row level security;
alter table public.tenant_payment_details enable row level security;

create policy "units_related_read" on public.units
    for select to authenticated using (public.can_read_property(owner_id, property_id));
create policy "units_manager_write" on public.units
    for all to authenticated
    using (public.can_read_property(owner_id, property_id) and public.can_write_owner(owner_id))
    with check (public.can_read_property(owner_id, property_id) and public.can_write_owner(owner_id));
create policy "tenant_payment_details_related_read" on public.tenant_payment_details
    for select to authenticated using (
        public.can_read_property(owner_id, property_id)
        or public.is_tenant_on_property(owner_id, property_id)
    );
create policy "tenant_payment_details_manager_write" on public.tenant_payment_details
    for all to authenticated
    using (public.can_read_property(owner_id, property_id) and public.can_write_owner(owner_id))
    with check (public.can_read_property(owner_id, property_id) and public.can_write_owner(owner_id));
create policy "access_requests_related_read" on public.tenant_access_requests
    for select to authenticated using (
        user_id = (select auth.uid()) or public.can_read_property(owner_id, property_id)
    );
create policy "proof_files_related_read" on public.proof_files
    for select to authenticated using (
        public.can_read_owner(owner_id) or public.is_tenant_for(owner_id, tenant_id)
    );
create policy "proof_files_owner_write" on public.proof_files
    for all to authenticated using (public.can_write_owner(owner_id))
    with check (public.can_write_owner(owner_id));
create policy "audit_logs_owner_read" on public.audit_logs
    for select to authenticated using (public.can_read_property(owner_id, property_id));

grant select, insert, update, delete on public.units to authenticated;
grant select, insert, update on public.tenant_payment_details to authenticated;
grant select on public.tenant_access_requests, public.proof_files, public.audit_logs to authenticated;
revoke all on public.property_access_codes, public.api_idempotency from public, anon, authenticated;

insert into storage.buckets (id, name, public, file_size_limit, allowed_mime_types)
values (
    'rental-proofs',
    'rental-proofs',
    false,
    2097152,
    array['image/jpeg', 'image/png', 'application/pdf']
)
on conflict (id) do update
set public = false,
    file_size_limit = excluded.file_size_limit,
    allowed_mime_types = excluded.allowed_mime_types;

drop policy if exists "proof_objects_insert_submitted_by_tenant" on storage.objects;
drop policy if exists "proof_objects_read_related" on storage.objects;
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
        or (
            bucket_id = 'rental-proofs'
            and exists (
            select 1
            from public.proof_files f
            join public.proofs p on p.owner_id = f.owner_id and p.id = f.proof_id
            where f.object_path = storage.objects.name
              and f.owner_id::text = split_part(storage.objects.name, '/', 1)
              and f.tenant_id::text = split_part(storage.objects.name, '/', 2)
              and p.submitted_by = (select auth.uid())
              and p.status = 'pending'
              and p.deleted_at is null
            )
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
        or (
            bucket_id = 'rental-proofs'
            and exists (
            select 1
            from public.proof_files f
            join public.proofs p on p.owner_id = f.owner_id and p.id = f.proof_id
            where f.object_path = storage.objects.name
              and (
                  public.can_read_property(p.owner_id, (
                      select t.property_id
                      from public.tenants t
                      where t.owner_id = p.owner_id and t.id = p.tenant_id
                  ))
                  or (p.deleted_at is null and public.is_tenant_for(p.owner_id, p.tenant_id))
              )
              and p.deleted_at is null
            )
        )
    );

create or replace function public.rentease_api(
    p_endpoint text,
    p_property_id uuid default null,
    p_payload jsonb default '{}'::jsonb,
    p_client_request_id uuid default null
)
returns jsonb
language plpgsql
security definer
set search_path = ''
as $$
declare
    actor uuid := auth.uid();
    property_row public.properties%rowtype;
    request_row public.tenant_access_requests%rowtype;
    proof_row public.proofs%rowtype;
    tenant_row public.tenants%rowtype;
    lease_row public.leases%rowtype;
    payment_row public.payments%rowtype;
    result jsonb;
    cached_response jsonb;
    code_value text;
    new_proof_id uuid;
    new_payment_id uuid;
    file_row jsonb;
    file_number integer := 0;
    object_path_value text;
    normalized_method text;
    amount_value numeric(12, 2);
    request_claimed boolean;
    duplicate_ids jsonb;
begin
    if actor is null then
        raise exception 'authentication required' using errcode = '42501';
    end if;

    if p_endpoint in (
        'requestAccess', 'approveAccessRequest', 'rejectAccessRequest',
        'uploadProof', 'approveProof', 'rejectProof', 'requestProofResubmission',
        'recordCashPayment', 'voidPayment', 'markNotificationRead', 'createAccessCode',
        'saveTenantPaymentInfo'
    ) and not (
        p_endpoint = 'requestAccess'
        and lower(coalesce(p_payload ->> 'operation', '')) = 'status'
    ) then
        if p_client_request_id is null then
            raise exception 'clientRequestId is required for mutations' using errcode = '22023';
        end if;
        insert into public.api_idempotency (actor_id, client_request_id)
        values (actor, p_client_request_id)
        on conflict do nothing;
        request_claimed := found;
        if not request_claimed then
            select i.response into cached_response
            from public.api_idempotency i
            where i.actor_id = actor and i.client_request_id = p_client_request_id;
            if cached_response is not null then
                return cached_response;
            end if;
            raise exception 'request is already being processed' using errcode = '55P03';
        end if;
    end if;

    case p_endpoint
        when 'acceptConsent' then
            result := jsonb_build_object(
                'ok', true,
                'data', jsonb_build_object('consent', jsonb_build_object('version', '1', 'acceptedAt', now()))
            );
        when 'acceptInvite' then
            result := jsonb_build_object(
                'ok', true,
                'data', jsonb_build_object('tenantId', public.accept_tenant_invite(p_payload ->> 'token'))
            );
        when 'whoami' then
            select p.* into property_row from public.properties p
            where p.id = p_property_id and p.deleted_at is null;
            result := jsonb_build_object(
                'ok', true,
                'data', jsonb_build_object(
                    'property',
                    jsonb_build_object(
                        'role',
                        case
                            when property_row.owner_id = actor then 'owner'
                            else coalesce((
                                select m.role
                                from public.account_memberships m
                                where m.owner_id = property_row.owner_id
                                  and m.user_id = actor
                                  and (m.property_id = p_property_id or m.property_id is null)
                                order by case m.role when 'manager' then 1 when 'accountant' then 2 else 3 end
                                limit 1
                            ), '')
                        end
                    )
                )
            );
        when 'getTenantPaymentInfo' then
            select p.* into property_row from public.properties p
            where p.id = p_property_id and p.deleted_at is null;
            if property_row.id is null
                or not public.can_read_property(property_row.owner_id, p_property_id)
                   and not public.is_tenant_on_property(property_row.owner_id, p_property_id) then
                raise exception 'not authorized to read payment details' using errcode = '42501';
            end if;
            result := jsonb_build_object(
                'ok', true,
                'data', jsonb_build_object(
                    'paymentInfo',
                    coalesce((
                        select jsonb_build_object(
                            'qrText', d.qr_text,
                            'instructions', d.instructions,
                            'currencyCode', 'PHP'
                        )
                        from public.tenant_payment_details d
                        where d.owner_id = property_row.owner_id and d.property_id = p_property_id
                    ), jsonb_build_object(
                        'qrText', '', 'instructions', '', 'currencyCode', 'PHP'
                    ))
                )
            );
        when 'saveTenantPaymentInfo' then
            select p.* into property_row from public.properties p
            where p.id = p_property_id and p.deleted_at is null;
            if property_row.id is null
                or not public.can_read_property(property_row.owner_id, p_property_id)
                or not public.can_write_owner(property_row.owner_id) then
                raise exception 'not authorized to update payment details' using errcode = '42501';
            end if;
            insert into public.tenant_payment_details (
                owner_id, property_id, qr_text, instructions, updated_at
            )
            values (
                property_row.owner_id,
                property_row.id,
                btrim(coalesce(p_payload ->> 'qrText', '')),
                btrim(coalesce(p_payload ->> 'instructions', '')),
                now()
            )
            on conflict (owner_id, property_id) do update
                set qr_text = excluded.qr_text,
                    instructions = excluded.instructions,
                    updated_at = excluded.updated_at;
            result := jsonb_build_object(
                'ok', true,
                'data', jsonb_build_object(
                    'paymentInfo', jsonb_build_object(
                        'qrText', btrim(coalesce(p_payload ->> 'qrText', '')),
                        'instructions', btrim(coalesce(p_payload ->> 'instructions', '')),
                        'currencyCode', 'PHP'
                    )
                )
            );
        when 'listMyInvoices' then
            result := jsonb_build_object(
                'ok', true,
                'data', jsonb_build_object(
                    'records',
                    jsonb_build_object(
                        'invoices',
                        coalesce((
                            select jsonb_agg(jsonb_build_object(
                                'id', i.id,
                                'propertyId', l.property_id,
                                'tenancyId', i.lease_id,
                                'tenantId', i.tenant_id,
                                'invoiceNumber', i.invoice_number,
                                'status', upper(i.status),
                                'issueDate', to_char(i.updated_at::date, 'YYYY-MM-DD'),
                                'dueDate', to_char(i.due_date, 'YYYY-MM-DD'),
                                'coveredStartDate', to_char(i.due_date, 'YYYY-MM-DD'),
                                'coveredEndDate', to_char(i.due_date, 'YYYY-MM-DD'),
                                'totalAmountMinor', round(i.amount_due * 100)::bigint,
                                'voidReason', null,
                                'settingsJson', '{}',
                                'updatedAtEpochMillis', extract(epoch from i.updated_at) * 1000
                            ) order by i.due_date desc, i.invoice_number)
                            from public.invoices i
                            join public.leases l on l.owner_id = i.owner_id and l.id = i.lease_id
                            join public.tenants t on t.owner_id = i.owner_id and t.id = i.tenant_id
                            where t.property_id = p_property_id
                              and i.deleted_at is null
                              and i.status in ('issued', 'paid', 'void')
                              and public.is_tenant_for(i.owner_id, i.tenant_id)
                        ), '[]'::jsonb),
                        'invoiceLines',
                        coalesce((
                            with visible_invoices as (
                                select i.id, i.owner_id, i.tenant_id, i.lease_id, i.amount_due, i.due_date
                                from public.invoices i
                                join public.leases l on l.owner_id = i.owner_id and l.id = i.lease_id
                                join public.tenants t on t.owner_id = i.owner_id and t.id = i.tenant_id
                                where t.property_id = p_property_id
                                  and i.deleted_at is null
                                  and i.status in ('issued', 'paid', 'void')
                                  and public.is_tenant_for(i.owner_id, i.tenant_id)
                            ),
                            matched_charge_lines as (
                                select i.id as invoice_id, c.description, c.amount, c.due_date, c.id as charge_id
                                from visible_invoices i
                                join public.charges c
                                  on c.owner_id = i.owner_id
                                 and c.tenant_id = i.tenant_id
                                 and c.lease_id = i.lease_id
                                 and c.due_date = i.due_date
                                 and c.status = 'open'
                                 and c.deleted_at is null
                                where (
                                    select coalesce(sum(c2.amount), 0)
                                    from public.charges c2
                                    where c2.owner_id = i.owner_id
                                      and c2.tenant_id = i.tenant_id
                                      and c2.lease_id = i.lease_id
                                      and c2.due_date = i.due_date
                                      and c2.status = 'open'
                                      and c2.deleted_at is null
                                ) = i.amount_due
                            ),
                            invoice_lines as (
                                select m.invoice_id, m.description,
                                       round(m.amount * 100)::bigint as amount_minor,
                                       m.due_date, m.charge_id
                                from matched_charge_lines m
                                union all
                                select i.id, 'Invoice total', round(i.amount_due * 100)::bigint,
                                       i.due_date, null::uuid
                                from visible_invoices i
                                where not exists (
                                    select 1 from matched_charge_lines m where m.invoice_id = i.id
                                )
                            )
                            select jsonb_agg(jsonb_build_object(
                                'invoiceId', invoice_id,
                                'description', description,
                                'amountMinor', amount_minor
                            ) order by invoice_id, due_date, charge_id)
                            from invoice_lines
                        ), '[]'::jsonb)
                    ),
                    'settings', jsonb_build_object('currencyCode', 'PHP')
                )
            );
        when 'createAccessCode' then
            select p.* into property_row from public.properties p
            where p.id = p_property_id and p.deleted_at is null;
            if property_row.id is null or not public.can_read_property(property_row.owner_id, p_property_id)
                or not public.can_write_owner(property_row.owner_id) then
                raise exception 'not authorized to create access code' using errcode = '42501';
            end if;
            code_value := upper(encode(extensions.gen_random_bytes(6), 'hex'));
            insert into public.property_access_codes (owner_id, property_id, code_hash, created_by)
            values (
                property_row.owner_id,
                property_row.id,
                encode(extensions.digest(convert_to(code_value, 'UTF8'), 'sha256'), 'hex'),
                actor
            );
            result := jsonb_build_object('ok', true, 'data', jsonb_build_object('code', code_value));
        when 'requestAccess' then
            if lower(coalesce(p_payload ->> 'operation', '')) = 'status' then
                select r.* into request_row
                from public.tenant_access_requests r
                where r.id = (p_payload ->> 'requestId')::uuid
                  and r.user_id = actor
                  and r.property_id = p_property_id;
                if request_row.id is null then
                    raise exception 'access request was not found' using errcode = 'P0002';
                end if;
                result := jsonb_build_object(
                    'ok', true,
                    'data', jsonb_build_object(
                        'requestId', request_row.id,
                        'propertyId', request_row.property_id,
                        'status', upper(request_row.status),
                        'tenantId', coalesce(request_row.tenant_id::text, ''),
                        'tenancyId', coalesce(request_row.lease_id::text, ''),
                        'rejectionReason', coalesce(request_row.rejection_reason, '')
                    )
                );
            else
            select p.* into property_row
            from public.properties p
            join public.property_access_codes c
              on c.owner_id = p.owner_id and c.property_id = p.id and c.revoked_at is null
            where c.code_hash = encode(
                extensions.digest(convert_to(upper(btrim(p_payload ->> 'propertyCode')), 'UTF8'), 'sha256'),
                'hex'
            )
              and p.deleted_at is null
            limit 1;
            if property_row.id is null then
                raise exception 'property code is invalid' using errcode = '22023';
            end if;
            insert into public.tenant_access_requests (
                owner_id, property_id, user_id, email, name, phone, unit_requested
            )
            values (
                property_row.owner_id,
                property_row.id,
                actor,
                lower(coalesce(auth.jwt() ->> 'email', '')),
                btrim(coalesce(p_payload ->> 'name', '')),
                btrim(coalesce(p_payload ->> 'phone', '')),
                btrim(coalesce(p_payload ->> 'unitRequested', ''))
            )
            returning * into request_row;
            result := jsonb_build_object(
                'ok', true,
                'data', jsonb_build_object(
                    'status', 'Submitted',
                    'requestId', request_row.id,
                    'propertyId', request_row.property_id,
                    'consent', jsonb_build_object('version', '1', 'acceptedAt', now())
                )
            );
            end if;
        when 'listAccessRequests' then
            select p.* into property_row from public.properties p
            where p.id = p_property_id and p.deleted_at is null;
            if property_row.id is null or not public.can_read_property(property_row.owner_id, p_property_id) then
                raise exception 'not authorized to list access requests' using errcode = '42501';
            end if;
            result := jsonb_build_object(
                'ok', true,
                'data', jsonb_build_object(
                    'records',
                    coalesce((
                        select jsonb_agg(jsonb_build_object(
                            'id', r.id, 'email', r.email, 'name', r.name, 'phone', r.phone,
                            'unitRequested', r.unit_requested, 'status', upper(r.status),
                            'rejectionReason', r.rejection_reason
                        ) order by r.created_at)
                        from public.tenant_access_requests r
                        where r.owner_id = property_row.owner_id and r.property_id = p_property_id
                    ), '[]'::jsonb)
                )
            );
        when 'approveAccessRequest' then
            select r.* into request_row from public.tenant_access_requests r
            where r.id = (p_payload ->> 'requestId')::uuid and r.status = 'pending'
            for update;
            if request_row.id is null
                or not public.can_read_property(request_row.owner_id, request_row.property_id)
                or not public.can_write_owner(request_row.owner_id) then
                raise exception 'not authorized or request is no longer pending' using errcode = '42501';
            end if;
            select u.* into property_row from public.properties u
            where u.id = request_row.property_id and u.owner_id = request_row.owner_id and u.deleted_at is null;
            if not exists (
                select 1 from public.units u
                where u.owner_id = request_row.owner_id
                  and u.property_id = request_row.property_id
                  and u.id = (p_payload ->> 'unitId')::uuid
            ) then
                raise exception 'unit does not belong to the requested property' using errcode = '23503';
            end if;
            amount_value := (p_payload ->> 'rentAmountMinor')::numeric / 100;
            if amount_value <= 0 then
                raise exception 'rent amount must be positive' using errcode = '22023';
            end if;
            insert into public.tenants (owner_id, property_id, name, email, phone)
            values (request_row.owner_id, request_row.property_id, request_row.name, request_row.email, request_row.phone)
            returning * into tenant_row;
            insert into public.leases (
                owner_id, property_id, tenant_id, unit_id, rent_amount, starts_on, ends_on,
                due_day, deposit_amount, status
            )
            values (
                request_row.owner_id,
                request_row.property_id,
                tenant_row.id,
                (p_payload ->> 'unitId')::uuid,
                amount_value,
                (p_payload ->> 'moveInDate')::date,
                nullif(p_payload ->> 'moveOutDate', '')::date,
                greatest(1, least(coalesce(nullif(p_payload ->> 'billingDay', '')::smallint, 1), 28)),
                coalesce(nullif(p_payload ->> 'depositAmountMinor', '')::numeric, 0) / 100,
                'active'
            )
            returning * into lease_row;
            insert into public.account_memberships (owner_id, user_id, role, tenant_id)
            values (request_row.owner_id, request_row.user_id, 'tenant', tenant_row.id)
            on conflict (owner_id, user_id, tenant_id) where role = 'tenant' do nothing;
            update public.tenant_access_requests
            set status = 'approved', tenant_id = tenant_row.id, lease_id = lease_row.id, updated_at = now()
            where id = request_row.id;
            insert into public.audit_logs (owner_id, property_id, actor_id, event_type, target_id)
            values (request_row.owner_id, request_row.property_id, actor, 'tenant_access_approved', request_row.id);
            result := jsonb_build_object(
                'ok', true,
                'data', jsonb_build_object('status', 'APPROVED', 'tenantId', tenant_row.id, 'leaseId', lease_row.id)
            );
        when 'rejectAccessRequest' then
            select r.* into request_row from public.tenant_access_requests r
            where r.id = (p_payload ->> 'requestId')::uuid and r.status = 'pending'
            for update;
            if request_row.id is null
                or not public.can_read_property(request_row.owner_id, request_row.property_id)
                or not public.can_write_owner(request_row.owner_id) then
                raise exception 'not authorized or request is no longer pending' using errcode = '42501';
            end if;
            if length(btrim(coalesce(p_payload ->> 'reason', ''))) = 0 then
                raise exception 'decline reason is required' using errcode = '22023';
            end if;
            update public.tenant_access_requests
            set status = 'declined', rejection_reason = btrim(p_payload ->> 'reason'), updated_at = now()
            where id = request_row.id;
            insert into public.audit_logs (owner_id, property_id, actor_id, event_type, target_id, details)
            values (
                request_row.owner_id, request_row.property_id, actor, 'tenant_access_declined',
                request_row.id, jsonb_build_object('reason', btrim(p_payload ->> 'reason'))
            );
            result := jsonb_build_object('ok', true, 'data', jsonb_build_object('status', 'DECLINED'));
        when 'uploadProof' then
            select p.* into property_row from public.properties p
            where p.id = p_property_id and p.deleted_at is null;
            select t.* into tenant_row
            from public.tenants t
            join public.account_memberships m
              on m.owner_id = t.owner_id and m.tenant_id = t.id and m.user_id = actor and m.role = 'tenant'
            where t.owner_id = property_row.owner_id and t.property_id = p_property_id and t.deleted_at is null
            limit 1;
            if tenant_row.id is null then
                raise exception 'tenant access is not approved for this property' using errcode = '42501';
            end if;
            amount_value := (p_payload ->> 'amountMinor')::numeric / 100;
            if amount_value <= 0 or coalesce(jsonb_typeof(p_payload -> 'files'), '') <> 'array'
                or coalesce(jsonb_array_length(p_payload -> 'files'), 0) not between 1 and 5 then
                raise exception 'proof amount and one to five files are required' using errcode = '22023';
            end if;
            if exists (
                select 1
                from jsonb_array_elements(p_payload -> 'files') f
                where coalesce(f ->> 'mimeType', '') not in ('image/jpeg', 'image/png', 'application/pdf')
                   or coalesce((f ->> 'sizeBytes')::bigint, 0) not between 1 and 2097152
                   or coalesce(f ->> 'sha256', '') !~ '^[0-9a-f]{64}$'
            ) then
                raise exception 'proof file type, size, or hash is invalid' using errcode = '22023';
            end if;
            select l.* into lease_row
            from public.leases l
            where l.owner_id = tenant_row.owner_id and l.tenant_id = tenant_row.id
              and l.status = 'active' and l.deleted_at is null
            order by l.starts_on desc limit 1;
            if lease_row.id is null then
                raise exception 'active tenancy is required to submit proof' using errcode = '22023';
            end if;
            new_proof_id := p_client_request_id;
            insert into public.proofs (
                id, owner_id, tenant_id, submitted_by, object_path, mime_type, size_bytes,
                amount, method, reference, paid_at, note, charge_ids, revision_number, supersedes_proof_id
            )
            values (
                new_proof_id, tenant_row.owner_id, tenant_row.id, actor, 'pending/' || new_proof_id::text,
                p_payload #>> '{files,0,mimeType}',
                (p_payload #>> '{files,0,sizeBytes}')::bigint,
                amount_value,
                coalesce(nullif(p_payload ->> 'method', ''), 'other'),
                nullif(btrim(coalesce(p_payload ->> 'reference', '')), ''),
                (p_payload ->> 'paidAt')::timestamptz,
                coalesce(p_payload ->> 'note', ''),
                coalesce(array(select jsonb_array_elements_text(p_payload -> 'chargeIds')::uuid), '{}'),
                case
                    when nullif(p_payload ->> 'supersedesProofId', '') is null then 1
                    else coalesce((
                        select p.revision_number + 1
                        from public.proofs p
                        where p.id = (p_payload ->> 'supersedesProofId')::uuid
                          and p.owner_id = tenant_row.owner_id
                          and p.tenant_id = tenant_row.id
                          and p.status = 'rejected'
                    ), 1)
                end,
                nullif(p_payload ->> 'supersedesProofId', '')::uuid
            );
            for file_row in select value from jsonb_array_elements(p_payload -> 'files')
            loop
                file_number := file_number + 1;
                object_path_value := tenant_row.owner_id::text || '/' || tenant_row.id::text || '/' ||
                    new_proof_id::text || '/' || file_number::text || '-' || gen_random_uuid()::text;
                insert into public.proof_files (
                    owner_id, tenant_id, proof_id, object_path, name, mime_type, size_bytes, sha256
                )
                values (
                    tenant_row.owner_id, tenant_row.id, new_proof_id, object_path_value,
                    left(coalesce(file_row ->> 'name', 'proof'), 120),
                    file_row ->> 'mimeType', (file_row ->> 'sizeBytes')::bigint, file_row ->> 'sha256'
                );
                if file_number = 1 then
                    update public.proofs
                    set object_path = object_path_value, client_mutation_id = gen_random_uuid()
                    where id = new_proof_id;
                end if;
            end loop;
            result := jsonb_build_object(
                'ok', true,
                'data', jsonb_build_object(
                    'proofId', new_proof_id,
                    'status', 'SUBMITTED',
                    'files',
                    coalesce((
                        select jsonb_agg(jsonb_build_object(
                            'id', f.id, 'path', f.object_path, 'mimeType', f.mime_type,
                            'sizeBytes', f.size_bytes, 'sha256', f.sha256
                        ) order by f.created_at)
                        from public.proof_files f where f.owner_id = tenant_row.owner_id and f.proof_id = new_proof_id
                    ), '[]'::jsonb)
                )
            );
        when 'approveProof' then
            select pr.* into proof_row
            from public.proofs pr
            join public.tenants t on t.owner_id = pr.owner_id and t.id = pr.tenant_id
            where pr.id = (p_payload ->> 'proofId')::uuid
              and pr.status = 'pending'
              and t.property_id = p_property_id
            for update of pr;
            if proof_row.id is null
                or not public.can_read_property(proof_row.owner_id, p_property_id)
                or not public.can_write_owner(proof_row.owner_id) then
                raise exception 'not authorized or proof is no longer pending' using errcode = '42501';
            end if;
            amount_value := coalesce(nullif(p_payload ->> 'approvedAmountMinor', '')::numeric, proof_row.amount * 100) / 100;
            select l.* into lease_row
            from public.leases l
            where l.owner_id = proof_row.owner_id and l.tenant_id = proof_row.tenant_id
              and l.status = 'active' and l.deleted_at is null
            order by l.starts_on desc limit 1;
            if lease_row.id is null or amount_value <= 0 then
                raise exception 'proof amount or active lease is invalid' using errcode = '22023';
            end if;
            normalized_method := case
                when lower(proof_row.method) = 'cash' then 'cash'
                when lower(proof_row.method) in ('bank', 'bank transfer', 'bank_transfer') then 'bank_transfer'
                when lower(proof_row.method) in ('gcash', 'maya', 'e-wallet', 'e_wallet', 'e_wallet') then 'e_wallet'
                when lower(proof_row.method) = 'check' then 'check'
                else 'other'
            end;
            new_payment_id := gen_random_uuid();
            perform public.record_payment(
                new_payment_id, proof_row.owner_id, proof_row.tenant_id, lease_row.id, amount_value,
                normalized_method, coalesce(proof_row.paid_at, now()), gen_random_uuid()
            );
            update public.payments
            set reference = proof_row.reference, client_mutation_id = gen_random_uuid()
            where id = new_payment_id;
            update public.proofs
            set status = 'accepted', payment_id = new_payment_id,
                client_mutation_id = gen_random_uuid(), updated_at = now()
            where id = proof_row.id;
            insert into public.audit_logs (owner_id, property_id, actor_id, event_type, target_id, details)
            values (
                proof_row.owner_id, p_property_id, actor, 'proof_approved', proof_row.id,
                jsonb_build_object('paymentId', new_payment_id, 'amount', amount_value)
            );
            insert into public.notifications (owner_id, recipient_user_id, tenant_id, kind, payload)
            values (
                proof_row.owner_id, proof_row.submitted_by, proof_row.tenant_id, 'proof_reviewed',
                jsonb_build_object('title', 'Payment approved', 'message', 'Your payment proof was approved.')
            );
            result := jsonb_build_object(
                'ok', true,
                'data', jsonb_build_object('status', 'APPROVED', 'paymentId', new_payment_id)
            );
        when 'rejectProof', 'requestProofResubmission' then
            select pr.* into proof_row
            from public.proofs pr
            join public.tenants t on t.owner_id = pr.owner_id and t.id = pr.tenant_id
            where pr.id = (p_payload ->> 'proofId')::uuid
              and pr.status = 'pending'
              and t.property_id = p_property_id
            for update of pr;
            if proof_row.id is null
                or not public.can_read_property(proof_row.owner_id, p_property_id)
                or not public.can_write_owner(proof_row.owner_id) then
                raise exception 'not authorized or proof is no longer pending' using errcode = '42501';
            end if;
            if length(btrim(coalesce(p_payload ->> 'reason', ''))) = 0 then
                raise exception 'decline reason is required' using errcode = '22023';
            end if;
            update public.proofs
            set status = 'rejected', rejection_reason = btrim(p_payload ->> 'reason'),
                client_mutation_id = gen_random_uuid(), updated_at = now()
            where id = proof_row.id;
            insert into public.audit_logs (owner_id, property_id, actor_id, event_type, target_id, details)
            values (
                proof_row.owner_id, p_property_id, actor, 'proof_declined', proof_row.id,
                jsonb_build_object('reason', btrim(p_payload ->> 'reason'))
            );
            insert into public.notifications (owner_id, recipient_user_id, tenant_id, kind, payload)
            values (
                proof_row.owner_id, proof_row.submitted_by, proof_row.tenant_id, 'proof_reviewed',
                jsonb_build_object('title', 'Payment proof declined', 'message', btrim(p_payload ->> 'reason'))
            );
            result := jsonb_build_object('ok', true, 'data', jsonb_build_object('status', 'REJECTED'));
        when 'recordCashPayment' then
            select t.* into tenant_row from public.tenants t
            where t.id = (p_payload ->> 'tenantId')::uuid and t.deleted_at is null;
            select l.* into lease_row from public.leases l
            where l.id = (p_payload ->> 'tenancyId')::uuid
              and l.owner_id = tenant_row.owner_id and l.tenant_id = tenant_row.id and l.deleted_at is null;
            if tenant_row.id is null or lease_row.id is null
                or not public.can_read_property(tenant_row.owner_id, lease_row.property_id)
                or not public.can_write_owner(tenant_row.owner_id) then
                raise exception 'not authorized to record payment for tenancy' using errcode = '42501';
            end if;
            amount_value := (p_payload ->> 'amountMinor')::numeric / 100;
            new_payment_id := gen_random_uuid();
            result := jsonb_build_object(
                'ok', true,
                'data', public.record_payment(
                    new_payment_id, tenant_row.owner_id, tenant_row.id, lease_row.id, amount_value,
                    'cash', (p_payload ->> 'paidAt')::date::timestamptz, gen_random_uuid()
                )
            );
            insert into public.audit_logs (owner_id, property_id, actor_id, event_type, target_id, details)
            values (
                tenant_row.owner_id, lease_row.property_id, actor, 'manual_payment_recorded',
                new_payment_id, jsonb_build_object('amount', amount_value)
            );
        when 'voidPayment' then
            select pm.* into payment_row
            from public.payments pm
            join public.leases l on l.owner_id = pm.owner_id and l.id = pm.lease_id
            where pm.id = (p_payload ->> 'paymentId')::uuid
              and l.property_id = p_property_id
              and pm.deleted_at is null
            for update of pm;
            if payment_row.id is null
                or not public.can_read_property(payment_row.owner_id, p_property_id)
                or not public.can_write_owner(payment_row.owner_id) then
                raise exception 'not authorized to void payment' using errcode = '42501';
            end if;
            if payment_row.status <> 'posted' then
                raise exception 'only posted payments can be voided' using errcode = '22023';
            end if;
            if length(btrim(coalesce(p_payload ->> 'reason', ''))) = 0 then
                raise exception 'void reason is required' using errcode = '22023';
            end if;
            update public.payment_allocations
            set deleted_at = now(), client_mutation_id = gen_random_uuid(), updated_at = now()
            where owner_id = payment_row.owner_id
              and payment_id = payment_row.id
              and deleted_at is null;
            update public.payments
            set status = 'void', void_reason = btrim(p_payload ->> 'reason'),
                client_mutation_id = gen_random_uuid(), updated_at = now()
            where id = payment_row.id;
            insert into public.audit_logs (owner_id, property_id, actor_id, event_type, target_id, details)
            values (
                payment_row.owner_id, p_property_id, actor, 'payment_voided', payment_row.id,
                jsonb_build_object('reason', btrim(p_payload ->> 'reason'), 'amount', payment_row.amount)
            );
            result := jsonb_build_object(
                'ok', true,
                'data', jsonb_build_object(
                    'paymentId', payment_row.id, 'status', 'VOID', 'reason', btrim(p_payload ->> 'reason')
                )
            );
        when 'listMyProofs' then
            result := jsonb_build_object(
                'ok', true,
                'data', jsonb_build_object(
                    'proofs',
                    coalesce((
                        select jsonb_agg(jsonb_build_object(
                            'id', pr.id, 'status', upper(pr.status), 'amountMinor', (pr.amount * 100)::bigint,
                            'paidAt', pr.paid_at, 'method', pr.method, 'reference', pr.reference,
                            'note', pr.note, 'rejectionReason', pr.rejection_reason,
                            'revisionNumber', pr.revision_number, 'chargeIds', to_jsonb(pr.charge_ids),
                            'attachments', coalesce((
                                select jsonb_agg(jsonb_build_object('id', f.id, 'name', f.name, 'mimeType', f.mime_type))
                                from public.proof_files f where f.owner_id = pr.owner_id and f.proof_id = pr.id
                            ), '[]'::jsonb)
                        ) order by pr.updated_at desc)
                        from public.proofs pr
                        where pr.deleted_at is null and public.is_tenant_for(pr.owner_id, pr.tenant_id)
                    ), '[]'::jsonb),
                    'dueOptions',
                    coalesce((
                        select jsonb_agg(jsonb_build_object(
                            'chargeId', c.id, 'label', c.description,
                            'periodLabel', to_char(c.due_date, 'FMMonth YYYY'), 'dueDate', c.due_date,
                            'outstandingMinor', (b.outstanding * 100)::bigint
                        ) order by c.due_date)
                        from public.charge_balances b
                        join public.charges c on c.owner_id = b.owner_id and c.id = b.charge_id
                        where public.is_tenant_for(c.owner_id, c.tenant_id)
                          and c.status = 'open' and b.outstanding > 0 and c.deleted_at is null
                    ), '[]'::jsonb),
                    'notifications',
                    coalesce((
                        select jsonb_agg(jsonb_build_object('id', n.id, 'title', n.payload ->> 'title',
                            'message', n.payload ->> 'message') order by n.created_at desc)
                        from public.notifications n
                        where n.deleted_at is null and n.tenant_id is not null
                          and public.is_tenant_for(n.owner_id, n.tenant_id)
                    ), '[]'::jsonb)
                )
            );
        when 'listPaymentRecords' then
            select p.* into property_row from public.properties p
            where p.id = p_property_id and p.deleted_at is null;
            if property_row.id is null or not public.can_read_property(property_row.owner_id, p_property_id) then
                raise exception 'not authorized to list payment records' using errcode = '42501';
            end if;
            result := jsonb_build_object(
                'ok', true,
                'data', jsonb_build_object(
                    'proofs',
                    coalesce((
                        select jsonb_agg(jsonb_build_object(
                            'id', pr.id, 'tenantId', pr.tenant_id, 'tenancyId', l.id,
                            'amountMinor', (pr.amount * 100)::bigint, 'paidAt', pr.paid_at,
                            'method', pr.method, 'reference', pr.reference, 'note', pr.note,
                            'status', upper(pr.status), 'rejectionReason', pr.rejection_reason,
                            'chargeIds', to_jsonb(pr.charge_ids),
                            'amountMismatch', abs(pr.amount - coalesce((
                                select sum(c.amount) from public.charges c
                                where c.owner_id = pr.owner_id and c.tenant_id = pr.tenant_id
                                  and c.id = any(pr.charge_ids) and c.deleted_at is null
                            ), 0)) > 0.01,
                            'duplicateProofIds', coalesce((
                                select jsonb_agg(other.id)
                                from public.proofs other
                                where other.owner_id = pr.owner_id and other.id <> pr.id
                                  and other.deleted_at is null
                                  and (
                                      (pr.reference is not null and lower(btrim(other.reference)) = lower(btrim(pr.reference)))
                                      or exists (
                                          select 1 from public.proof_files f
                                          join public.proof_files other_file
                                            on other_file.owner_id = f.owner_id and other_file.sha256 = f.sha256
                                          where f.owner_id = pr.owner_id and f.proof_id = pr.id
                                            and other_file.proof_id = other.id and other_file.id <> f.id
                                      )
                                  )
                            ), '[]'::jsonb),
                            'attachments', coalesce((
                                select jsonb_agg(jsonb_build_object('id', f.id, 'name', f.name, 'mimeType', f.mime_type))
                                from public.proof_files f where f.owner_id = pr.owner_id and f.proof_id = pr.id
                            ), '[]'::jsonb)
                        ) order by pr.updated_at desc)
                        from public.proofs pr
                        join public.tenants t on t.owner_id = pr.owner_id and t.id = pr.tenant_id
                        join public.leases l on l.owner_id = pr.owner_id and l.tenant_id = pr.tenant_id and l.status = 'active'
                        where pr.owner_id = property_row.owner_id and t.property_id = p_property_id and pr.deleted_at is null
                    ), '[]'::jsonb),
                    'payments',
                    coalesce((
                        select jsonb_agg(jsonb_build_object(
                            'id', pm.id, 'tenantId', pm.tenant_id, 'amountMinor', (pm.amount * 100)::bigint,
                            'paidAt', pm.paid_at, 'method', pm.method, 'source', 'manual',
                            'status', upper(pm.status), 'voidReason', pm.void_reason
                        ) order by pm.paid_at desc)
                        from public.payments pm
                        join public.leases l on l.owner_id = pm.owner_id and l.id = pm.lease_id
                        where pm.owner_id = property_row.owner_id and l.property_id = p_property_id
                          and pm.deleted_at is null
                    ), '[]'::jsonb),
                    'allocations',
                    coalesce((
                        select jsonb_agg(jsonb_build_object(
                            'paymentId', a.payment_id, 'chargeId', a.charge_id, 'amountMinor', (a.amount * 100)::bigint
                        ))
                        from public.payment_allocations a
                        join public.payments pm on pm.owner_id = a.owner_id and pm.id = a.payment_id
                        join public.leases l on l.owner_id = pm.owner_id and l.id = pm.lease_id
                        where a.owner_id = property_row.owner_id and l.property_id = p_property_id and a.deleted_at is null
                    ), '[]'::jsonb)
                )
            );
        when 'listNotifications' then
            result := jsonb_build_object(
                'ok', true,
                'data', jsonb_build_object(
                    'notifications',
                    coalesce((
                        select jsonb_agg(jsonb_build_object(
                            'id', n.id, 'title', n.payload ->> 'title', 'message', n.payload ->> 'message',
                            'readAtEpochMillis', case when n.read_at is null then '' else extract(epoch from n.read_at) * 1000 end
                        ) order by n.created_at desc)
                        from public.notifications n
                        where n.deleted_at is null
                          and (n.recipient_user_id = actor or
                              (n.tenant_id is not null and public.is_tenant_for(n.owner_id, n.tenant_id)) or
                              public.can_read_owner(n.owner_id))
                    ), '[]'::jsonb)
                )
            );
        when 'markNotificationRead' then
            update public.notifications n
            set read_at = now(), client_mutation_id = gen_random_uuid(), updated_at = now()
            where n.id = (p_payload ->> 'notificationId')::uuid
              and n.deleted_at is null
              and (n.recipient_user_id = actor or
                  (n.tenant_id is not null and public.is_tenant_for(n.owner_id, n.tenant_id)) or
                  public.can_write_owner(n.owner_id));
            if not found then
                raise exception 'notification is unavailable' using errcode = '42501';
            end if;
            result := jsonb_build_object('ok', true, 'data', jsonb_build_object('updated', true));
        else
            raise exception 'unsupported Supabase endpoint: %', p_endpoint using errcode = '22023';
    end case;

    if p_client_request_id is not null and p_endpoint in (
        'requestAccess', 'approveAccessRequest', 'rejectAccessRequest',
        'uploadProof', 'approveProof', 'rejectProof', 'requestProofResubmission',
        'recordCashPayment', 'markNotificationRead', 'createAccessCode',
        'voidPayment',
        'saveTenantPaymentInfo'
    ) then
        update public.api_idempotency
        set response = result
        where actor_id = actor and client_request_id = p_client_request_id;
    end if;
    return result;
end;
$$;

revoke all on function public.rentease_api(text, uuid, jsonb, uuid) from public, anon;
grant execute on function public.rentease_api(text, uuid, jsonb, uuid) to authenticated;
